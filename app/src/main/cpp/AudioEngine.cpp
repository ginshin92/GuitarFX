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
    sr_ = static_cast<float>(sr);
    mixer_.prepare(sr_);
    recDelayMax_ = static_cast<int>(0.6f * sr_);
    recDelay_.init(recDelayMax_);
    playing_.store(false);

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
    recording_.store(false);
    playing_.store(false);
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

// ---------------------------------------------------------------------------
// Backing track loading (non-realtime thread)
// ---------------------------------------------------------------------------
bool AudioEngine::backingBegin(int sampleRate, int channels, int expectedFrames) {
    if (sampleRate <= 0 || channels <= 0) return false;
    staging_ = std::make_unique<bk::Track>();
    staging_->rate = sampleRate;
    staging_->frames = 0;
    backCh_ = channels;
    backMaxFrames_ = static_cast<int64_t>(15) * 60 * sampleRate;  // 15 minutes max
    const int64_t want = std::min<int64_t>(std::max(expectedFrames, 0), backMaxFrames_);
    staging_->pcm.reserve(static_cast<size_t>(want) * 2);
    return true;
}

bool AudioEngine::backingAppend(const int16_t *d, int count) {
    if (!staging_ || backCh_ <= 0 || count <= 0) return false;
    const int ch = backCh_;
    const int nFrames = count / ch;
    if (staging_->frames + nFrames > backMaxFrames_) return false;
    auto &pcm = staging_->pcm;
    const size_t base = pcm.size();
    pcm.resize(base + static_cast<size_t>(nFrames) * 2);
    for (int i = 0; i < nFrames; ++i) {
        const int16_t l = d[i * ch];
        const int16_t r = ch >= 2 ? d[i * ch + 1] : l;
        pcm[base + static_cast<size_t>(i) * 2] = l;
        pcm[base + static_cast<size_t>(i) * 2 + 1] = r;
    }
    staging_->frames += nFrames;
    return true;
}

float AudioEngine::backingEnd() {
    if (!staging_ || staging_->frames < 2) {
        staging_.reset();
        return 0.0f;
    }
    const float duration = static_cast<float>(staging_->frames) / static_cast<float>(staging_->rate);
    playing_.store(false);
    bk::Track *fresh = staging_.release();
    bk::Track *old = track_.exchange(fresh, std::memory_order_acq_rel);
    // The audio thread may still be reading `old` for a moment, so free it only
    // two loads from now.
    delete retired_[retiredIdx_];
    retired_[retiredIdx_] = old;
    retiredIdx_ ^= 1;
    return duration;
}

// ---------------------------------------------------------------------------
// Recording
// ---------------------------------------------------------------------------
int AudioEngine::recordStart() {
    if (!running_.load() || recording_.load()) return 0;
    const int sr = sampleRate_.load();
    if (sr <= 0) return 0;
    ring_.init(static_cast<size_t>(sr) * 20);  // 20 s of headroom for the writer thread
    recording_.store(true, std::memory_order_release);
    return sr;
}

int AudioEngine::recordRead(int16_t *out, int maxFrames) {
    if (maxFrames <= 0) return 0;
    return static_cast<int>(ring_.pop(out, static_cast<size_t>(maxFrames)));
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

    // Backing track and recording settings, read once per block.
    mixer_.setTrack(track_.load(std::memory_order_acquire));
    const double seekTo = seekReq_.exchange(-1.0, std::memory_order_acq_rel);
    if (seekTo >= 0.0) mixer_.seek(seekTo);
    const bool play = playing_.load(std::memory_order_relaxed);
    const float backVol = ctl_[C_BACK_VOL].load(std::memory_order_relaxed);
    const float offsetMs = ctl_[C_REC_OFFSET_MS].load(std::memory_order_relaxed);
    const bool recBacking = ctl_[C_REC_BACKING].load(std::memory_order_relaxed) > 0.5f;
    const bool rec = recording_.load(std::memory_order_acquire);
    int delayFrames = static_cast<int>(offsetMs * 0.001f * sr_);
    delayFrames = std::max(0, std::min(delayFrames, recDelayMax_));

    float blockPeak = 0.0f;
    for (int32_t i = 0; i < frames; ++i) {
        const float in = inBuf_[i];
        const float a = in < 0.0f ? -in : in;
        if (a > blockPeak) blockPeak = a;

        // Guitar through the effects chain.
        float gL, gR;
        chain_.process(in, gL, gR);

        // Backing track: mixed after the effects, so it is never processed by them.
        float bL, bR;
        mixer_.next(play, backVol, bL, bR);

        // Recording: the backing track is delayed by the sync offset so it lines up
        // with the guitar, which reaches the recording later than the backing track.
        float dL, dR;
        recDelay_.process(bL, bR, delayFrames, dL, dR);
        if (rec) {
            float rl = gL + (recBacking ? dL : 0.0f);
            float rr = gR + (recBacking ? dR : 0.0f);
            rl = std::max(-1.0f, std::min(1.0f, rl));
            rr = std::max(-1.0f, std::min(1.0f, rr));
            ring_.push(static_cast<int16_t>(rl * 32767.0f), static_cast<int16_t>(rr * 32767.0f));
        }

        // What you hear in the headphones.
        const float outL = std::max(-1.0f, std::min(1.0f, gL + bL));  // hard safety clip
        const float outR = std::max(-1.0f, std::min(1.0f, gR + bR));

        for (int32_t c = 0; c < outCh; ++c) {
            const float v = (c == 0) ? outL : (c == 1 ? outR : 0.5f * (outL + outR));
            if (isFloat) outF[i * outCh + c] = v;
            else outS[i * outCh + c] = static_cast<int16_t>(v * 32767.0f);
        }
    }
    posSec_.store(mixer_.positionSec(), std::memory_order_relaxed);
    if (mixer_.takeFinished()) playing_.store(false, std::memory_order_relaxed);
    if (blockPeak > inPeak_.load(std::memory_order_relaxed)) inPeak_.store(blockPeak, std::memory_order_relaxed);
    if (frames < numFrames) {
        const size_t sz = isFloat ? sizeof(float) : sizeof(int16_t);
        std::memset(static_cast<char *>(audioData) + sz * frames * outCh, 0,
                    sz * (numFrames - frames) * outCh);
    }
    return oboe::DataCallbackResult::Continue;
}
