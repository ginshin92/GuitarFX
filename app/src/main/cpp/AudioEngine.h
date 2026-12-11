#pragma once

#include <oboe/Oboe.h>
#include <oboe/OboeExtensions.h>
#include <atomic>
#include <memory>
#include <string>
#include <vector>
#include "Effects.h"

// Full-duplex: input stream is read inside the output callback, run through the
// effects chain, and written to the output.
// Everything inside onAudioReady must stay real-time safe:
// no allocation, no locks, no logging, no JNI calls.
class AudioEngine : public oboe::AudioStreamDataCallback {
public:
    AudioEngine() {
        for (int i = 0; i < fx::P_COUNT; ++i) params_[i].store(fx::kDefaults[i]);
    }

    bool start();
    void stop();

    void setParam(int id, float v) {
        if (id >= 0 && id < fx::P_COUNT) params_[id].store(v, std::memory_order_relaxed);
    }
    // Peak input level (0..1) since the last call.
    float getInputLevel() { return inPeak_.exchange(0.0f); }

    float getLatencyMs();
    int getBufferFrames() const { return bufferFrames_.load(); }
    int getSampleRate() const { return sampleRate_.load(); }
    bool isRunning() const { return running_.load(); }

    // Set output buffer = multiplier x burst size. Returns new buffer size in frames, or -1.
    int setBufferMultiplier(int multiplier);
    // Human-readable report of what the device actually granted.
    std::string getDiagnostics();

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream,
                                          void *audioData,
                                          int32_t numFrames) override;

private:
    std::shared_ptr<oboe::AudioStream> inStream_;
    std::shared_ptr<oboe::AudioStream> outStream_;
    std::vector<float> inBuf_;

    fx::FxChain chain_;
    std::atomic<float> params_[fx::P_COUNT];
    std::atomic<float> inPeak_{0.0f};

    std::atomic<bool> running_{false};
    std::atomic<int> bufferFrames_{0};
    std::atomic<int> sampleRate_{0};
    bool flushed_ = false;
    bool outIsFloat_ = true;
    std::string cfgName_;
};
