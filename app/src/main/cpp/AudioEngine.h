#pragma once

#include <oboe/Oboe.h>
#include <oboe/OboeExtensions.h>
#include <atomic>
#include <memory>
#include <string>
#include <vector>
#include "Backing.h"
#include "Effects.h"

// Full-duplex: input stream is read inside the output callback, run through the
// effects chain, and written to the output.
// Everything inside onAudioReady must stay real-time safe:
// no allocation, no locks, no logging, no JNI calls.
class AudioEngine : public oboe::AudioStreamDataCallback {
public:
    AudioEngine() {
        for (int i = 0; i < fx::P_COUNT; ++i) params_[i].store(fx::kDefaults[i]);
        ctl_[C_BACK_VOL].store(0.8f);
        ctl_[C_REC_OFFSET_MS].store(30.0f);
        ctl_[C_REC_BACKING].store(1.0f);
    }

    bool start();
    void stop();

    void setParam(int id, float v) {
        if (id >= 0 && id < fx::P_COUNT) params_[id].store(v, std::memory_order_relaxed);
    }
    // Peak input level (0..1) since the last call.
    float getInputLevel() { return inPeak_.exchange(0.0f); }

    // ---- controls: backing volume, recording options ----
    enum Ctl : int { C_BACK_VOL = 0, C_REC_OFFSET_MS, C_REC_BACKING, C_COUNT };
    void setControl(int id, float v) {
        if (id >= 0 && id < C_COUNT) ctl_[id].store(v, std::memory_order_relaxed);
    }

    // ---- backing track (call from a non-realtime thread) ----
    bool backingBegin(int sampleRate, int channels, int expectedFrames);
    bool backingAppend(const int16_t *data, int count);  // count = int16 samples (frames * channels)
    float backingEnd();                                   // duration in seconds, 0 on failure
    void setPlaying(bool p) { playing_.store(p); }
    bool isPlaying() const { return playing_.load(); }
    void seekBacking(float sec) { seekReq_.store(static_cast<double>(sec)); }
    float getBackingPosition() const { return static_cast<float>(posSec_.load()); }

    // ---- recording ----
    int recordStart();  // returns the sample rate, or 0 if recording is not possible
    void recordStop() { recording_.store(false); }
    bool isRecording() const { return recording_.load(); }
    int recordRead(int16_t *out, int maxFrames);
    int getRecordDropped() const { return ring_.dropped(); }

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

    std::atomic<float> ctl_[C_COUNT];
    bk::BackingMixer mixer_;
    bk::DelayLine recDelay_;
    bk::SpscRing ring_;
    std::unique_ptr<bk::Track> staging_;
    std::atomic<bk::Track *> track_{nullptr};
    bk::Track *retired_[2] = {nullptr, nullptr};
    int retiredIdx_ = 0;
    int backCh_ = 0;
    int64_t backMaxFrames_ = 0;
    std::atomic<bool> playing_{false};
    std::atomic<bool> recording_{false};
    std::atomic<double> seekReq_{-1.0};
    std::atomic<double> posSec_{0.0};
    float sr_ = 48000.0f;
    int recDelayMax_ = 0;

    std::atomic<bool> running_{false};
    std::atomic<int> bufferFrames_{0};
    std::atomic<int> sampleRate_{0};
    bool flushed_ = false;
    bool outIsFloat_ = true;
    std::string cfgName_;
};
