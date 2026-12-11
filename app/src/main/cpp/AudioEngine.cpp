#include "AudioEngine.h"
#include <algorithm>
#include <cstring>

static constexpr int32_t kMaxFrames = 4096;

bool AudioEngine::start() {
    if (running_.load()) return true;

    inBuf_.assign(kMaxFrames, 0.0f);
    flushed_ = false;

    // Output stream first (it drives the callback)
    oboe::AudioStreamBuilder outB;
    outB.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(oboe::Usage::Media)
        ->setDataCallback(this);
    if (outB.openStream(outStream_) != oboe::Result::OK) return false;

    int32_t sr = outStream_->getSampleRate();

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

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream *stream,
                                                   void *audioData,
                                                   int32_t numFrames) {
    auto *out = static_cast<float *>(audioData);
    const int32_t frames = std::min(numFrames, kMaxFrames);
    const int32_t outCh = stream->getChannelCount();

    if (!inStream_) {
        std::memset(out, 0, sizeof(float) * numFrames * outCh);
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

    const float g = gain_.load(std::memory_order_relaxed);
    for (int32_t i = 0; i < frames; ++i) {
        float s = inBuf_[i] * g;
        // --- effects chain goes here (gate -> drive -> EQ -> delay -> reverb -> cab) ---
        s = std::max(-1.0f, std::min(1.0f, s));  // hard safety clip
        for (int32_t c = 0; c < outCh; ++c) out[i * outCh + c] = s;
    }
    if (frames < numFrames) {
        std::memset(out + frames * outCh, 0, sizeof(float) * (numFrames - frames) * outCh);
    }
    return oboe::DataCallbackResult::Continue;
}
