#pragma once
// Simple guitar effects chain (header-only, no dependencies).
// Chain: input gain -> noise gate -> overdrive -> 3-band EQ -> delay -> reverb -> master
// Real-time safe after prepare(): no allocation, no locks.

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace fx {

constexpr float kPi = 3.14159265358979323846f;

// Parameter ids. Keep in sync with Kotlin object P (MainActivity.kt).
enum Param : int {
    P_IN_GAIN = 0, P_MASTER,
    P_GATE_ON, P_GATE_THR,                                  // thr in dB
    P_DRIVE_ON, P_DRIVE_AMT, P_DRIVE_TONE, P_DRIVE_LEVEL,   // 0..1
    P_EQ_ON, P_EQ_BASS, P_EQ_MID, P_EQ_TREBLE,              // dB
    P_DELAY_ON, P_DELAY_TIME, P_DELAY_FB, P_DELAY_MIX,      // time in ms
    P_REVERB_ON, P_REVERB_SIZE, P_REVERB_MIX,
    P_COUNT
};

inline constexpr float kDefaults[P_COUNT] = {
    1.0f, 1.0f,
    0.0f, -60.0f,
    0.0f, 0.5f, 0.5f, 0.3f,
    0.0f, 0.0f, 0.0f, 0.0f,
    0.0f, 350.0f, 0.35f, 0.3f,
    0.0f, 0.5f, 0.25f
};

inline float clampf(float x, float lo, float hi) { return x < lo ? lo : (x > hi ? hi : x); }
inline float dbToLin(float db) { return std::pow(10.0f, db / 20.0f); }
inline float undenorm(float v) { return std::fabs(v) < 1e-15f ? 0.0f : v; }

// Cheap tanh-like soft clipper: continuous, exactly +-1 beyond |x| >= 3.
inline float softclip(float x) {
    if (x >= 3.0f) return 1.0f;
    if (x <= -3.0f) return -1.0f;
    const float x2 = x * x;
    return x * (27.0f + x2) / (27.0f + 9.0f * x2);
}

// One-pole smoother for parameter changes (avoids zipper noise / clicks).
struct Sm {
    float v = 0.f, t = 0.f, c = 0.01f;
    inline float next() { v += (t - v) * c; return v; }
    inline void snap() { v = t; }
};

struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;
    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
    void set(float nb0, float nb1, float nb2, float a0, float na1, float na2) {
        const float inv = 1.0f / a0;
        b0 = nb0 * inv; b1 = nb1 * inv; b2 = nb2 * inv; a1 = na1 * inv; a2 = na2 * inv;
    }
    void setPeaking(float sr, float f, float q, float gainDb) {
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * kPi * f / sr, cw = std::cos(w0), sw = std::sin(w0);
        const float alpha = sw / (2.0f * q);
        set(1.0f + alpha * A, -2.0f * cw, 1.0f - alpha * A,
            1.0f + alpha / A, -2.0f * cw, 1.0f - alpha / A);
    }
    void setLowShelf(float sr, float f, float gainDb) {
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * kPi * f / sr, cw = std::cos(w0), sw = std::sin(w0);
        const float alpha = sw / 2.0f * std::sqrt(2.0f);
        const float beta = 2.0f * std::sqrt(A) * alpha;
        set(A * ((A + 1) - (A - 1) * cw + beta),
            2.0f * A * ((A - 1) - (A + 1) * cw),
            A * ((A + 1) - (A - 1) * cw - beta),
            (A + 1) + (A - 1) * cw + beta,
            -2.0f * ((A - 1) + (A + 1) * cw),
            (A + 1) + (A - 1) * cw - beta);
    }
    void setHighShelf(float sr, float f, float gainDb) {
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * kPi * f / sr, cw = std::cos(w0), sw = std::sin(w0);
        const float alpha = sw / 2.0f * std::sqrt(2.0f);
        const float beta = 2.0f * std::sqrt(A) * alpha;
        set(A * ((A + 1) + (A - 1) * cw + beta),
            -2.0f * A * ((A - 1) + (A + 1) * cw),
            A * ((A + 1) + (A - 1) * cw - beta),
            (A + 1) - (A - 1) * cw + beta,
            2.0f * ((A - 1) - (A + 1) * cw),
            (A + 1) - (A - 1) * cw - beta);
    }
};

// Freeverb building blocks
struct Comb {
    std::vector<float> buf;
    int idx = 0;
    float store = 0.f;
    void init(int n) { buf.assign(std::max(1, n), 0.0f); idx = 0; store = 0.f; }
    inline float process(float in, float fb, float d1, float d2) {
        const float out = buf[idx];
        store = undenorm(out * d2 + store * d1);
        buf[idx] = undenorm(in + store * fb);
        if (++idx >= (int)buf.size()) idx = 0;
        return out;
    }
};

struct Allpass {
    std::vector<float> buf;
    int idx = 0;
    void init(int n) { buf.assign(std::max(1, n), 0.0f); idx = 0; }
    inline float process(float in) {
        const float b = buf[idx];
        const float out = -in + b;
        buf[idx] = undenorm(in + b * 0.5f);
        if (++idx >= (int)buf.size()) idx = 0;
        return out;
    }
};

class FxChain {
public:
    // Call from a non-realtime thread (allocates).
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        const float c10 = 1.0f - std::exp(-1.0f / (0.010f * sr_));
        for (Sm *s : {&sIn_, &sMaster_, &sDriveEn_, &sDriveGain_, &sDriveLevel_,
                      &sEqEn_, &sDelMix_, &sRevMix_}) s->c = c10;

        gateAtk_ = 1.0f - std::exp(-1.0f / (0.002f * sr_));
        gateRel_ = 1.0f - std::exp(-1.0f / (0.060f * sr_));
        envDecay_ = std::exp(-1.0f / (0.030f * sr_));
        hpA_ = 1.0f - std::exp(-2.0f * kPi * 90.0f / sr_);
        dampA_ = 1.0f - std::exp(-2.0f * kPi * 4000.0f / sr_);
        delayC_ = 1.0f - std::exp(-1.0f / (0.080f * sr_));

        dSize_ = (int)(sr_ * 1.1f) + 8;
        delayBuf_.assign(dSize_, 0.0f);
        dWi_ = 0; fbLp_ = 0.f;

        static const int kComb[8] = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
        static const int kAp[4] = {556, 441, 341, 225};
        const float k = sr_ / 44100.0f;
        for (int i = 0; i < 8; ++i) {
            combL_[i].init((int)(kComb[i] * k + 0.5f));
            combR_[i].init((int)((kComb[i] + 23) * k + 0.5f));
        }
        for (int i = 0; i < 4; ++i) {
            apL_[i].init((int)(kAp[i] * k + 0.5f));
            apR_[i].init((int)((kAp[i] + 23) * k + 0.5f));
        }

        env_ = 0.f; gateGain_ = 1.f; gateOpen_ = true;
        hpLp_ = tone1_ = tone2_ = 0.f;
        eqLo_ = eqMid_ = eqHi_ = Biquad();
        lastBass_ = lastMid_ = lastTreble_ = 1e9f;
        first_ = true;
    }

    // Real-time safe. p = array of P_COUNT values.
    void setParams(const float *p) {
        sIn_.t = clampf(p[P_IN_GAIN], 0.f, 8.f);
        sMaster_.t = clampf(p[P_MASTER], 0.f, 4.f);

        gateOn_ = p[P_GATE_ON] > 0.5f;
        gateThr_ = dbToLin(clampf(p[P_GATE_THR], -90.f, -10.f));

        sDriveEn_.t = p[P_DRIVE_ON] > 0.5f ? 1.f : 0.f;
        const float driveGain = std::pow(10.0f, clampf(p[P_DRIVE_AMT], 0.f, 1.f) * 2.0f);  // 1x..100x
        sDriveGain_.t = driveGain;
        // level knob with automatic makeup so more drive does not mean much louder
        sDriveLevel_.t = clampf(p[P_DRIVE_LEVEL], 0.f, 1.f) * 2.0f / std::pow(driveGain, 0.33f);
        const float tone = clampf(p[P_DRIVE_TONE], 0.f, 1.f);
        toneA_ = 1.0f - std::exp(-2.0f * kPi * (600.0f + tone * tone * 9000.0f) / sr_);

        sEqEn_.t = p[P_EQ_ON] > 0.5f ? 1.f : 0.f;
        const float bass = clampf(p[P_EQ_BASS], -12.f, 12.f);
        const float mid = clampf(p[P_EQ_MID], -12.f, 12.f);
        const float treble = clampf(p[P_EQ_TREBLE], -12.f, 12.f);
        if (bass != lastBass_) { eqLo_.setLowShelf(sr_, 100.0f, bass); lastBass_ = bass; }
        if (mid != lastMid_) { eqMid_.setPeaking(sr_, 800.0f, 0.7f, mid); lastMid_ = mid; }
        if (treble != lastTreble_) { eqHi_.setHighShelf(sr_, 3000.0f, treble); lastTreble_ = treble; }

        delayTarget_ = clampf(p[P_DELAY_TIME] * 0.001f * sr_, 20.0f, (float)(dSize_ - 8));
        delayFb_ = clampf(p[P_DELAY_FB], 0.f, 0.88f);
        sDelMix_.t = p[P_DELAY_ON] > 0.5f ? clampf(p[P_DELAY_MIX], 0.f, 1.f) : 0.f;

        revFb_ = 0.70f + clampf(p[P_REVERB_SIZE], 0.f, 1.f) * 0.25f;
        sRevMix_.t = p[P_REVERB_ON] > 0.5f ? clampf(p[P_REVERB_MIX], 0.f, 1.f) : 0.f;

        if (first_) {
            for (Sm *s : {&sIn_, &sMaster_, &sDriveEn_, &sDriveGain_, &sDriveLevel_,
                          &sEqEn_, &sDelMix_, &sRevMix_}) s->snap();
            delaySm_ = delayTarget_;
            first_ = false;
        }
    }

    inline void process(float x, float &outL, float &outR) {
        x *= sIn_.next();

        // --- noise gate ---
        {
            const float a = std::fabs(x);
            env_ = a > env_ ? a : env_ * envDecay_;
            if (gateOn_) {
                if (!gateOpen_ && env_ > gateThr_) gateOpen_ = true;
                else if (gateOpen_ && env_ < gateThr_ * 0.6f) gateOpen_ = false;
            }
            const float target = (gateOn_ && !gateOpen_) ? 0.f : 1.f;
            gateGain_ += (target - gateGain_) * (target > gateGain_ ? gateAtk_ : gateRel_);
            x *= gateGain_;
        }

        // --- overdrive ---
        {
            const float en = sDriveEn_.next();
            const float gd = sDriveGain_.next();
            const float lv = sDriveLevel_.next();
            hpLp_ += hpA_ * (x - hpLp_);
            const float v = (x - hpLp_) * gd;
            const float d = softclip(v + kBias) - kBiasClip;  // slight asymmetry
            tone1_ += toneA_ * (d - tone1_);
            tone2_ += toneA_ * (tone1_ - tone2_);
            x += en * (tone2_ * lv - x);
        }

        // --- 3 band EQ ---
        {
            const float en = sEqEn_.next();
            const float y = eqHi_.process(eqMid_.process(eqLo_.process(x)));
            x += en * (y - x);
        }

        // --- delay ---
        {
            const float dm = sDelMix_.next();
            delaySm_ += (delayTarget_ - delaySm_) * delayC_;
            float rp = (float)dWi_ - delaySm_;
            if (rp < 0.f) rp += (float)dSize_;
            int i0 = (int)rp;
            const float fr = rp - (float)i0;
            if (i0 >= dSize_) i0 -= dSize_;
            int i1 = i0 + 1;
            if (i1 >= dSize_) i1 = 0;
            const float d = delayBuf_[i0] * (1.0f - fr) + delayBuf_[i1] * fr;
            fbLp_ += dampA_ * (d - fbLp_);
            fbLp_ = undenorm(fbLp_);
            delayBuf_[dWi_] = undenorm(x + fbLp_ * delayFb_);
            if (++dWi_ >= dSize_) dWi_ = 0;
            x += dm * d;
        }

        // --- reverb (Freeverb style, stereo) ---
        {
            const float rm = sRevMix_.next();
            const float rin = x * 0.015f;
            float wl = 0.f, wr = 0.f;
            for (int i = 0; i < 8; ++i) {
                wl += combL_[i].process(rin, revFb_, kDamp1, kDamp2);
                wr += combR_[i].process(rin, revFb_, kDamp1, kDamp2);
            }
            for (int i = 0; i < 4; ++i) {
                wl = apL_[i].process(wl);
                wr = apR_[i].process(wr);
            }
            outL = x + rm * wl * kRevWet;
            outR = x + rm * wr * kRevWet;
        }

        const float m = sMaster_.next();
        outL *= m;
        outR *= m;
    }

private:
    static constexpr float kBias = 0.10f;
    static constexpr float kBiasClip = 0.10f * (27.0f + 0.01f) / (27.0f + 0.09f);  // softclip(0.1)
    static constexpr float kDamp1 = 0.4f;
    static constexpr float kDamp2 = 0.6f;
    static constexpr float kRevWet = 3.0f;

    float sr_ = 48000.f;
    bool first_ = true;

    Sm sIn_, sMaster_, sDriveEn_, sDriveGain_, sDriveLevel_, sEqEn_, sDelMix_, sRevMix_;

    // gate
    bool gateOn_ = false, gateOpen_ = true;
    float gateThr_ = 0.001f, env_ = 0.f, gateGain_ = 1.f;
    float gateAtk_ = 0.01f, gateRel_ = 0.001f, envDecay_ = 0.999f;

    // drive
    float hpA_ = 0.01f, hpLp_ = 0.f, toneA_ = 0.1f, tone1_ = 0.f, tone2_ = 0.f;

    // eq
    Biquad eqLo_, eqMid_, eqHi_;
    float lastBass_ = 1e9f, lastMid_ = 1e9f, lastTreble_ = 1e9f;

    // delay
    std::vector<float> delayBuf_;
    int dSize_ = 1, dWi_ = 0;
    float delaySm_ = 1000.f, delayTarget_ = 1000.f, delayC_ = 0.001f;
    float delayFb_ = 0.3f, fbLp_ = 0.f, dampA_ = 0.4f;

    // reverb
    Comb combL_[8], combR_[8];
    Allpass apL_[4], apR_[4];
    float revFb_ = 0.8f;
};

}  // namespace fx
