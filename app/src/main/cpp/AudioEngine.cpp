#include "AudioEngine.h"
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>

static constexpr int32_t kMaxFrames = 4096;

namespace {
struct OutCfg {
    oboe::AudioFormat fmt;
    oboe::Usage usage;
    const char *name;
};
// Some devices only grant the fast (low latency) path for certain format/usage combos.
const OutCfg kCfgs[] = {
    {oboe::AudioFormat::Float, oboe::Usage::Game, "Float/Game"},
    {oboe::AudioFormat::I16, oboe::Usage::Game, "I16/Game"},
    {oboe::AudioFormat::I16, oboe::Usage::Media, "I16/Media"},
    {oboe::AudioFormat::Float, oboe::Usage::Media, "Float/Media"},
};

oboe::Result openOutput(const OutCfg &c, oboe::AudioStreamDataCallback *cb,
                        std::shared_ptr<oboe::AudioStream> &out) {
    oboe::AudioStreamBuilder b;
    b.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(c.fmt)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(c.usage)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(cb);
    return b.openStream(out);
}
}  // namespace

bool AudioEngine::start() {
    if (running_.load()) return true;

    inBuf_.assign(kMaxFrames, 0.0f);
    flushed_ = false;

    // Ask the system to allow MMAP (fast path) where it can. Harmless if unsupported.
    oboe::OboeExtensions::setMMapEnabled(true);

    // Output stream first (it drives the callback). Try several configs and
    // keep the first one the device actually grants as LowLatency.
    bool gotFast = false;
    for (const OutCfg &c : kCfgs) {
        std::shared_ptr<oboe::AudioStream> s;
        if (openOutput(c, this, s) != oboe::Result::OK) continue;
        if (s->getPerformanceMode() == oboe::PerformanceMode::LowLatency) {
            outStream_ = s;
            cfgName_ = c.name;
            gotFast = true;
            break;
        }
        s->close();
    }
    if (!gotFast) {
        if (openOutput(kCfgs[0], this, outStream_) != oboe::Result::OK) return false;
        cfgName_ = "none got LowLatency";
    }
    outIsFloat_ = (outStream_->getFormat() == oboe::AudioFormat::Float);

    int32_t sr = outStream_->getSampleRate();
    chain_.prepare(static_cast<float>(sr));

    // Input stream: same sample rate, mono, unprocessed (no AGC / noise suppression)
    oboe::AudioStreamBuilder inB;
    inB.setDirection(oboe::Direction::Input)
       ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
       ->setSharingMode(oboe::SharingMode::Exclusive)
       ->setFormat(oboe::AudioFormat::Float)
       ->setChannelCount(oboe::ChannelCount::Mono)
       ->setSampleRate(sr)
       ->setInputPreset(oboe::InputPreset::Unprocessed);
    if (inB.openStream(inStream_) != oboe::Result::OK) {
        outStream_->close();
        outStream_.reset();
        return false;
    }

    // Smallest practical buffer: 2 bursts on output
    int32_t burst = outStream_->getFramesPerBurst();
    outStream_->setBufferSizeInFrames(burst * 2);

    sampleRate_.store(sr);
    bufferFrames_.store(outStream_->getBufferSizeInFrames());

    if (inStream_->requestStart() != oboe::Result::OK ||
        outStream_->requestStart() != oboe::Result::OK) {
        stop();
        return false;
    }
    running_.store(true);
    return true;
}

void AudioEngine::stop() {
    running_.store(false);
    if (outStream_) { outStream_->stop(); outStream_->close(); outStream_.reset(); }
    if (inStream_)  { inStream_->stop();  inStream_->close();  inStream_.reset(); }
}

float AudioEngine::getLatencyMs() {
    if (!running_.load() || !outStream_ || !inStream_) return -1.0f;
    float total = 0.0f;
    auto o = outStream_->calculateLatencyMillis();
    auto i = inStream_->calculateLatencyMillis();
    if (o) total += static_cast<float>(o.value());
    if (i) total += static_cast<float>(i.value());
    return total > 0.0f ? total : -1.0f;
}

int AudioEngine::setBufferMultiplier(int multiplier) {
    if (!running_.load() || !outStream_) return -1;
    multiplier = std::max(1, std::min(8, multiplier));
    int32_t burst = outStream_->getFramesPerBurst();
    auto r = outStream_->setBufferSizeInFrames(burst * multiplier);
    int32_t now = r ? r.value() : outStream_->getBufferSizeInFrames();
    bufferFrames_.store(now);
    return now;
}

std::string AudioEngine::getDiagnostics() {
    if (!running_.load() || !outStream_ || !inStream_) return "Not running";

    char buf[1400];
    auto outLat = outStream_->calculateLatencyMillis();
    auto inLat = inStream_->calculateLatencyMillis();
    auto xr = outStream_->getXRunCount();

    snprintf(buf, sizeof(buf),
             "CONFIG: %s\n"
             "MMAP supported: %s | used out: %s, in: %s\n"
             "OUTPUT\n"
             "  API: %s | Format: %s\n"
             "  Perf mode: %s (asked LowLatency)\n"
             "  Sharing: %s (asked Exclusive)\n"
             "  Burst: %d | Buffer: %d | Capacity: %d frames\n"
             "  Device id: %d | Rate: %d Hz\n"
             "  Latency: %.1f ms | Underruns: %d\n"
             "INPUT\n"
             "  API: %s\n"
             "  Perf mode: %s (asked LowLatency)\n"
             "  Sharing: %s (asked Exclusive)\n"
             "  Burst: %d | Buffer: %d frames\n"
             "  Device id: %d | Preset: %s\n"
             "  Latency: %.1f ms",
             cfgName_.c_str(),
             oboe::OboeExtensions::isMMapSupported() ? "yes" : "no",
             oboe::OboeExtensions::isMMapUsed(outStream_.get()) ? "yes" : "no",
             oboe::OboeExtensions::isMMapUsed(inStream_.get()) ? "yes" : "no",
             oboe::convertToText(outStream_->getAudioApi()),
             oboe::convertToText(outStream_->getFormat()),
             oboe::convertToText(outStream_->getPerformanceMode()),
             oboe::convertToText(outStream_->getSharingMode()),
             outStream_->getFramesPerBurst(),
             outStream_->getBufferSizeInFrames(),
             outStream_->getBufferCapacityInFrames(),
             outStream_->getDeviceId(),
             outStream_->getSampleRate(),
             outLat ? outLat.value() : -1.0,
             xr ? xr.value() : -1,
             oboe::convertToText(inStream_->getAudioApi()),
             oboe::convertToText(inStream_->getPerformanceMode()),
             oboe::convertToText(inStream_->getSharingMode()),
             inStream_->getFramesPerBurst(),
             inStream_->getBufferSizeInFrames(),
             inStream_->getDeviceId(),
             oboe::convertToText(inStream_->getInputPreset()),
             inLat ? inLat.value() : -1.0);
    return std::string(buf);
}

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream *stream,
                                                   void *audioData,
                                                   int32_t numFrames) {
    const int32_t outCh = stream->getChannelCount();
    const int32_t frames = std::min(numFrames, kMaxFrames);
    const bool isFloat = outIsFloat_;
    auto *outF = static_cast<float *>(audioData);
    auto *outS = static_cast<int16_t *>(audioData);

    if (!inStream_) {
        std::memset(audioData, 0,
                    (isFloat ? sizeof(float) : sizeof(int16_t)) * numFrames * outCh);
        return oboe::DataCallbackResult::Continue;
    }

    // First callback: drop any input that piled up before output started,
    // otherwise it becomes permanent extra latency.
    if (!flushed_) {
        while (true) {
            auto r = inStream_->read(inBuf_.data(), kMaxFrames, 0);
            if (!r || r.value() <= 0) break;
        }
        flushed_ = true;
    }

    int32_t got = 0;
    auto r = inStream_->read(inBuf_.data(), frames, 0);  // timeout 0 = non-blocking
    if (r && r.value() > 0) got = r.value();
    if (got < frames) {
        std::memset(inBuf_.data() + got, 0, sizeof(float) * (frames - got));
    }

    float p[fx::P_COUNT];
    for (int i = 0; i < fx::P_COUNT; ++i) p[i] = params_[i].load(std::memory_order_relaxed);
    chain_.setParams(p);

    float blockPeak = 0.0f;
    for (int32_t i = 0; i < frames; ++i) {
        const float in = inBuf_[i];
        const float a = in < 0.0f ? -in : in;
        if (a > blockPeak) blockPeak = a;

        float outL, outR;
        chain_.process(in, outL, outR);
        outL = std::max(-1.0f, std::min(1.0f, outL));  // hard safety clip
        outR = std::max(-1.0f, std::min(1.0f, outR));

        for (int32_t c = 0; c < outCh; ++c) {
            const float v = (c == 0) ? outL : (c == 1 ? outR : 0.5f * (outL + outR));
            if (isFloat) outF[i * outCh + c] = v;
            else outS[i * outCh + c] = static_cast<int16_t>(v * 32767.0f);
        }
    }
    if (blockPeak > inPeak_.load(std::memory_order_relaxed)) inPeak_.store(blockPeak, std::memory_order_relaxed);
    if (frames < numFrames) {
        const size_t sz = isFloat ? sizeof(float) : sizeof(int16_t);
        std::memset(static_cast<char *>(audioData) + sz * frames * outCh, 0,
                    sz * (numFrames - frames) * outCh);
    }
    return oboe::DataCallbackResult::Continue;
}
