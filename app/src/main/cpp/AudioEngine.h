#pragma once

#include <oboe/Oboe.h>
#include <atomic>
#include <memory>
#include <string>
#include <vector>

// Full-duplex passthrough: input stream is read inside the output callback.
// Everything inside onAudioReady must stay real-time safe:
// no allocation, no locks, no logging, no JNI calls.
class AudioEngine : public oboe::AudioStreamDataCallback {
public:
    bool start();
    void stop();

    void setGain(float g) { gain_.store(g, std::memory_order_relaxed); }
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

    std::atomic<float> gain_{1.0f};
    std::atomic<bool> running_{false};
    std::atomic<int> bufferFrames_{0};
    std::atomic<int> sampleRate_{0};
    bool flushed_ = false;
};
