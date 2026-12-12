#pragma once
// Backing track playback + recording helpers (header-only, no Android dependencies).
// The backing track is mixed AFTER the effects chain, so it never goes through the effects.

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace bk {

// Decoded song: interleaved stereo int16 at the file's own sample rate.
struct Track {
    std::vector<int16_t> pcm;
    int rate = 48000;
    int64_t frames = 0;
};

// Reads a Track at the engine sample rate (Catmull-Rom interpolation),
// with short fades on play/pause so there are no clicks.
class BackingMixer {
public:
    void prepare(float sr) {
        sr_ = sr;
        fadeC_ = 1.0f - std::exp(-1.0f / (0.005f * sr));
        volC_ = 1.0f - std::exp(-1.0f / (0.020f * sr));
        track_ = nullptr;
        pos_ = 0.0; step_ = 1.0;
        fade_ = 0.f; vol_ = 0.f;
        finished_ = false;
    }
    void setTrack(const Track *t) {
        if (t == track_) return;
        track_ = t;
        pos_ = 0.0; fade_ = 0.f; finished_ = false;
        step_ = t ? (double)t->rate / (double)sr_ : 1.0;
    }
    void seek(double sec) {
        if (!track_) return;
        const double p = sec * (double)track_->rate;
        pos_ = std::max(0.0, std::min(p, (double)(track_->frames - 1)));
        finished_ = false;
    }
    double positionSec() const { return track_ ? pos_ / (double)track_->rate : 0.0; }
    // True once after the song reached its end (position is reset to 0).
    bool takeFinished() { const bool f = finished_; finished_ = false; return f; }

    inline void next(bool play, float vol, float &l, float &r) {
        const float target = (play && track_) ? 1.f : 0.f;
        fade_ += (target - fade_) * fadeC_;
        vol_ += (vol - vol_) * volC_;
        l = r = 0.f;
        if (!track_ || finished_) return;
        if (target == 0.f && fade_ < 1e-4f) { fade_ = 0.f; return; }
        if (pos_ >= (double)(track_->frames - 1)) {
            finished_ = true; pos_ = 0.0; fade_ = 0.f;
            return;
        }
        const int64_t i = (int64_t)pos_;
        const float t = (float)(pos_ - (double)i);
        float s[2];
        for (int ch = 0; ch < 2; ++ch) {
            const float p0 = smp(i - 1, ch), p1 = smp(i, ch), p2 = smp(i + 1, ch), p3 = smp(i + 2, ch);
            s[ch] = p1 + 0.5f * t * (p2 - p0 + t * (2.f * p0 - 5.f * p1 + 4.f * p2 - p3 +
                                                   t * (3.f * (p1 - p2) + p3 - p0)));
        }
        pos_ += step_;
        const float g = fade_ * vol_;
        l = s[0] * g;
        r = s[1] * g;
    }

private:
    inline float smp(int64_t i, int ch) const {
        if (i < 0) i = 0;
        if (i > track_->frames - 1) i = track_->frames - 1;
        return (float)track_->pcm[(size_t)i * 2 + (size_t)ch] * (1.0f / 32768.0f);
    }
    const Track *track_ = nullptr;
    float sr_ = 48000.f, fadeC_ = 0.01f, volC_ = 0.01f, fade_ = 0.f, vol_ = 0.f;
    double pos_ = 0.0, step_ = 1.0;
    bool finished_ = false;
};

// Lock-free single producer (audio thread) / single consumer (writer thread) ring of stereo int16 frames.
class SpscRing {
public:
    void init(size_t frames) {  // not realtime; only call while nobody pushes/pops
        buf_.assign(frames * 2, 0);
        cap_ = frames;
        head_.store(0); tail_.store(0); dropped_.store(0);
    }
    inline bool push(int16_t l, int16_t r) {
        const size_t h = head_.load(std::memory_order_relaxed);
        const size_t t = tail_.load(std::memory_order_acquire);
        if (h - t >= cap_) { dropped_.fetch_add(1, std::memory_order_relaxed); return false; }
        const size_t k = (h % cap_) * 2;
        buf_[k] = l; buf_[k + 1] = r;
        head_.store(h + 1, std::memory_order_release);
        return true;
    }
    size_t pop(int16_t *out, size_t maxFrames) {
        const size_t t = tail_.load(std::memory_order_relaxed);
        const size_t h = head_.load(std::memory_order_acquire);
        const size_t n = std::min(h - t, maxFrames);
        for (size_t i = 0; i < n; ++i) {
            const size_t k = ((t + i) % cap_) * 2;
            out[2 * i] = buf_[k]; out[2 * i + 1] = buf_[k + 1];
        }
        tail_.store(t + n, std::memory_order_release);
        return n;
    }
    int dropped() const { return (int)dropped_.load(); }
private:
    std::vector<int16_t> buf_;
    size_t cap_ = 1;
    std::atomic<size_t> head_{0}, tail_{0};
    std::atomic<int> dropped_{0};
};

// Delays the backing track inside the recording so it lines up with the (late) guitar.
class DelayLine {
public:
    void init(int maxFrames) {
        n_ = maxFrames + 1;
        l_.assign(n_, 0.f); r_.assign(n_, 0.f);
        idx_ = 0;
    }
    inline void process(float inL, float inR, int d, float &outL, float &outR) {
        l_[idx_] = inL; r_[idx_] = inR;
        int rp = idx_ - d; if (rp < 0) rp += n_;
        outL = l_[rp]; outR = r_[rp];
        if (++idx_ >= n_) idx_ = 0;
    }
    int maxDelay() const { return n_ - 1; }
private:
    std::vector<float> l_, r_;
    int n_ = 1, idx_ = 0;
};

}  // namespace bk
