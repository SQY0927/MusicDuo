#include <jni.h>
#include <oboe/Oboe.h>
#include <oboe/AudioStream.h>
#include <oboe/Utilities.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <new>
#include <utility>
#include <vector>

namespace {

constexpr int kBandCount = 31;
constexpr int kEffectCount = 18;
// 31 gains + 31 Q values + 18 effects + 17 master/control values.
constexpr int kParamCount = 97;
constexpr int kGainOffset = 0;
constexpr int kQOffset = 31;
constexpr int kEffectOffset = 62;
constexpr int kEqEnabled = 80;
constexpr int kSoftMode = 81;
constexpr int kDynamicEqEnabled = 82;
constexpr int kDynamicThreshold = 83;
constexpr int kDynamicRatio = 84;
constexpr int kChannelMode = 85;
constexpr int kSurroundEnabled = 86;
constexpr int kSplitEnabled = 87;
constexpr int kLeftGain = 88;
constexpr int kRightGain = 89;
constexpr int kLinearPhaseEnabled = 90;
constexpr int kDynamicAttack = 91;
constexpr int kDynamicRelease = 92;
constexpr int kMidSideEnabled = 93;
constexpr int kLimiterEnabled = 94;
constexpr int kLimiterThreshold = 95;
constexpr int kLimiterRelease = 96;

constexpr float kPi = 3.14159265358979323846f;
constexpr float kTwoPi = 2.0f * kPi;
constexpr std::size_t kFirTaps = 1024;
constexpr std::size_t kFirBlock = 1024;
constexpr int kResamplePhases = 32;
constexpr int kResampleHalfWidth = 16;
constexpr int kHistoryFrames = 1024;
constexpr int kMeterCount = 5;
constexpr float kFrequencies[kBandCount] = {
    20.0f, 25.0f, 31.5f, 40.0f, 50.0f, 63.0f, 80.0f, 100.0f, 125.0f,
    160.0f, 200.0f, 250.0f, 315.0f, 400.0f, 500.0f, 630.0f, 800.0f,
    1000.0f, 1250.0f, 1600.0f, 2000.0f, 2500.0f, 3150.0f, 4000.0f,
    5000.0f, 6300.0f, 8000.0f, 10000.0f, 12500.0f, 16000.0f, 20000.0f
};

float clampf(float value, float low, float high) {
    return std::max(low, std::min(high, value));
}

float dbToGain(float db) { return std::pow(10.0f, db / 20.0f); }
float gainToDb(float gain) { return 20.0f * std::log10(std::max(gain, 1.0e-12f)); }
float finiteOr(float value, float fallback = 0.0f) {
    return std::isfinite(value) ? value : fallback;
}

struct Biquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() { z1 = z2 = 0.0f; }

    float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return std::isfinite(y) ? y : 0.0f;
    }

    void peak(float frequency, float q, float gainDb, float sampleRate) {
        const float nyquist = sampleRate * 0.5f;
        const float f = clampf(frequency, 0.1f, nyquist * 0.995f);
        const float w = kTwoPi * f / sampleRate;
        const float a = dbToGain(gainDb);
        const float alpha = std::sin(w) / (2.0f * std::max(0.05f, q));
        const float a0 = 1.0f + alpha / a;
        b0 = (1.0f + alpha * a) / a0;
        b1 = (-2.0f * std::cos(w)) / a0;
        b2 = (1.0f - alpha * a) / a0;
        a1 = b1;
        a2 = (1.0f - alpha / a) / a0;
    }

    void bandPass(float frequency, float q, float sampleRate) {
        const float f = clampf(frequency, 0.1f, sampleRate * 0.495f);
        const float w = kTwoPi * f / sampleRate;
        const float alpha = std::sin(w) / (2.0f * std::max(0.05f, q));
        const float a0 = 1.0f + alpha;
        b0 = alpha / a0;
        b1 = 0.0f;
        b2 = -alpha / a0;
        a1 = (-2.0f * std::cos(w)) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void lowPass(float frequency, float q, float sampleRate) {
        const float f = clampf(frequency, 0.1f, sampleRate * 0.495f);
        const float w = kTwoPi * f / sampleRate;
        const float alpha = std::sin(w) / (2.0f * std::max(0.05f, q));
        const float cw = std::cos(w);
        const float a0 = 1.0f + alpha;
        b0 = ((1.0f - cw) * 0.5f) / a0;
        b1 = (1.0f - cw) / a0;
        b2 = b0;
        a1 = (-2.0f * cw) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void highPass(float frequency, float q, float sampleRate) {
        const float f = clampf(frequency, 0.1f, sampleRate * 0.495f);
        const float w = kTwoPi * f / sampleRate;
        const float alpha = std::sin(w) / (2.0f * std::max(0.05f, q));
        const float cw = std::cos(w);
        const float a0 = 1.0f + alpha;
        b0 = ((1.0f + cw) * 0.5f) / a0;
        b1 = (-(1.0f + cw)) / a0;
        b2 = b0;
        a1 = (-2.0f * cw) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void shelf(float frequency, float q, float gainDb, float sampleRate, bool high) {
        const float f = clampf(frequency, 0.1f, sampleRate * 0.495f);
        const float w = kTwoPi * f / sampleRate;
        const float a = dbToGain(gainDb);
        const float alpha = std::sin(w) / (2.0f * std::max(0.05f, q));
        const float beta = 2.0f * std::sqrt(a) * alpha;
        const float cw = std::cos(w);
        const float a0 = (a + 1.0f) + (a - 1.0f) * cw + beta;
        if (high) {
            b0 = a * ((a + 1.0f) - (a - 1.0f) * cw + beta) / a0;
            b1 = -2.0f * a * ((a - 1.0f) - (a + 1.0f) * cw) / a0;
            b2 = a * ((a + 1.0f) - (a - 1.0f) * cw - beta) / a0;
            a1 = 2.0f * ((a - 1.0f) - (a + 1.0f) * cw) / a0;
        } else {
            b0 = a * ((a + 1.0f) + (a - 1.0f) * cw - beta) / a0;
            b1 = 2.0f * a * ((a - 1.0f) + (a + 1.0f) * cw) / a0;
            b2 = a * ((a + 1.0f) + (a - 1.0f) * cw + beta) / a0;
            a1 = -2.0f * ((a - 1.0f) + (a + 1.0f) * cw) / a0;
        }
        a2 = ((a + 1.0f) + (a - 1.0f) * cw - beta) / a0;
    }

    std::complex<float> response(float w) const {
        const std::complex<float> e1 = std::polar(1.0f, -w);
        const std::complex<float> e2 = std::polar(1.0f, -2.0f * w);
        const std::complex<float> numerator = b0 + b1 * e1 + b2 * e2;
        const std::complex<float> denominator = 1.0f + a1 * e1 + a2 * e2;
        return numerator / denominator;
    }
};

struct Fft {
    explicit Fft(std::size_t size) : size_(size), reversed_(size), roots_(size / 2) {
        const int bits = static_cast<int>(std::log2(static_cast<double>(size_)));
        for (std::size_t i = 0; i < size_; ++i) {
            unsigned int value = static_cast<unsigned int>(i);
            unsigned int reversed = 0;
            for (int bit = 0; bit < bits; ++bit) {
                reversed = (reversed << 1U) | (value & 1U);
                value >>= 1U;
            }
            reversed_[i] = reversed;
        }
        for (std::size_t i = 0; i < size_ / 2; ++i) {
            const float angle = -kTwoPi * static_cast<float>(i) / static_cast<float>(size_);
            roots_[i] = std::complex<float>(std::cos(angle), std::sin(angle));
        }
    }

    void transform(std::vector<std::complex<float>> &values, bool inverse) const {
        for (std::size_t i = 0; i < size_; ++i) {
            if (i < reversed_[i]) std::swap(values[i], values[reversed_[i]]);
        }
        for (std::size_t length = 2; length <= size_; length <<= 1U) {
            const std::size_t half = length / 2;
            const std::size_t stride = size_ / length;
            for (std::size_t start = 0; start < size_; start += length) {
                for (std::size_t j = 0; j < half; ++j) {
                    std::complex<float> twiddle = roots_[j * stride];
                    if (inverse) {
                        // Conjugate without constructing another lookup table.
                        twiddle = std::conj(twiddle);
                    }
                    const std::complex<float> odd = twiddle * values[start + j + half];
                    const std::complex<float> even = values[start + j];
                    values[start + j] = even + odd;
                    values[start + j + half] = even - odd;
                }
            }
        }
        if (inverse) {
            const float scale = 1.0f / static_cast<float>(size_);
            for (auto &value : values) value *= scale;
        }
    }

private:
    std::size_t size_;
    std::vector<std::size_t> reversed_;
    std::vector<std::complex<float>> roots_;
};

float besselI0(float x) {
    float sum = 1.0f;
    float term = 1.0f;
    const float halfX = x * 0.5f;
    for (int k = 1; k < 48; ++k) {
        term *= halfX / static_cast<float>(k);
        const float add = term * term;
        sum += add;
        if (add < sum * 1.0e-8f) break;
    }
    return sum;
}

// 32-phase, 33-tap windowed-sinc polyphase interpolator. The same tables are
// used by playback, block rendering, and the 4x true-peak meter.
struct Resampler {
    float sourceRate = 44100.0f;
    float targetRate = 48000.0f;
    std::array<std::array<float, kResampleHalfWidth * 2 + 1>, kResamplePhases> taps{};
    std::array<std::array<float, kResampleHalfWidth + 1>, 2> history{};
    int64_t lastFrame = -1;

    Resampler() { setRates(sourceRate, targetRate); }

    void setRates(float inputRate, float outputRate) {
        sourceRate = std::max(8000.0f, inputRate);
        targetRate = std::max(8000.0f, outputRate);
        const float ratio = sourceRate / targetRate;
        const float halfWidth = static_cast<float>(kResampleHalfWidth);
        const float beta = 8.6f;
        const float i0Beta = besselI0(beta);
        for (int phase = 0; phase < kResamplePhases; ++phase) {
            const float offset = static_cast<float>(phase) / kResamplePhases;
            for (int tap = 0; tap <= kResampleHalfWidth * 2; ++tap) {
                const float distance = static_cast<float>(tap - kResampleHalfWidth) + offset;
                const float normalized = distance / halfWidth;
                const float window = std::abs(normalized) < 1.0f
                    ? besselI0(beta * std::sqrt(std::max(0.0f, 1.0f - normalized * normalized))) / i0Beta
                    : 0.0f;
                const float sinc = std::abs(distance) < 1.0e-7f
                    ? 1.0f
                    : std::sin(kPi * distance / ratio) / (kPi * distance / ratio);
                taps[phase][tap] = sinc * window * std::min(1.0f, ratio);
            }
        }
        reset();
    }

    void reset() {
        for (auto &channel : history) channel.fill(0.0f);
        lastFrame = -1;
    }

    void advanceTo(int64_t frame, const float *stereo) {
        if (frame <= lastFrame) return;
        if (frame != lastFrame + 1) {
            // Seeking or underrun: avoid iterating across an arbitrary gap.
            for (auto &channel : history) channel.fill(0.0f);
        }
        for (int channel = 0; channel < 2; ++channel) {
            for (int i = 0; i < kResampleHalfWidth; ++i) {
                history[channel][i] = history[channel][i + 1];
            }
            history[channel][kResampleHalfWidth] = stereo ? stereo[channel] : 0.0f;
        }
        lastFrame = frame;
    }

    std::array<float, 2> sample(double position) const {
        double integral = 0.0;
        const double fraction = std::modf(std::max(0.0, position), &integral);
        int phase = static_cast<int>(std::floor(fraction * kResamplePhases));
        if (phase < 0) phase = 0;
        if (phase >= kResamplePhases) phase = kResamplePhases - 1;
        std::array<float, 2> result{0.0f, 0.0f};
        for (int channel = 0; channel < 2; ++channel) {
            float sum = 0.0f;
            for (int tap = 0; tap <= kResampleHalfWidth * 2; ++tap) {
                sum += taps[phase][tap] * history[channel][tap];
            }
            result[channel] = sum;
        }
        return result;
    }
};

struct Compressor {
    float thresholdDb = -24.0f;
    float ratio = 2.0f;
    float attackMs = 10.0f;
    float releaseMs = 200.0f;
    float envelopeDb = 0.0f;

    void reset() { envelopeDb = 0.0f; }

    float gain(float input, float sampleRate) {
        const float level = gainToDb(std::abs(input));
        const float over = level - thresholdDb;
        const float knee = 12.0f;
        float targetDb;
        if (over <= -knee * 0.5f) {
            targetDb = 0.0f;
        } else if (over >= knee * 0.5f) {
            targetDb = (1.0f / std::max(1.0f, ratio) - 1.0f) * over;
        } else {
            const float x = over + knee * 0.5f;
            targetDb = (1.0f / std::max(1.0f, ratio) - 1.0f) * x * x / (2.0f * knee);
        }
        const float ms = targetDb < envelopeDb ? attackMs : releaseMs;
        const float coefficient = std::exp(-1.0f / (sampleRate * std::max(0.01f, ms) * 0.001f));
        envelopeDb = targetDb + coefficient * (envelopeDb - targetDb);
        return dbToGain(clampf(envelopeDb, -60.0f, 0.0f));
    }
};

struct Limiter {
    bool enabled = true;
    float thresholdDb = -1.0f;
    float releaseMs = 80.0f;
    float envelopeDb = 0.0f;
    float lastReductionDb = 0.0f;

    void reset() {
        envelopeDb = 0.0f;
        lastReductionDb = 0.0f;
    }

    float gain(float left, float right, float sampleRate) {
        if (!enabled) {
            lastReductionDb = 0.0f;
            return 1.0f;
        }
        const float peak = std::max(std::abs(left), std::abs(right));
        const float targetDb = std::min(0.0f, thresholdDb - gainToDb(peak));
        // Fixed 1 ms attack, with a stereo-linked peak envelope.
        const float attackCoefficient = std::exp(-1.0f / (sampleRate * 0.001f));
        const float releaseCoefficient = std::exp(-1.0f / (sampleRate * std::max(1.0f, releaseMs) * 0.001f));
        const float coefficient = targetDb < envelopeDb ? attackCoefficient : releaseCoefficient;
        envelopeDb = targetDb + coefficient * (envelopeDb - targetDb);
        const float result = dbToGain(clampf(envelopeDb, -60.0f, 0.0f));
        lastReductionDb = std::max(0.0f, -gainToDb(result));
        return result;
    }
};

struct DelayLine {
    std::vector<float> line;
    std::size_t index = 0;

    void set(float sampleRate, float seconds) {
        line.assign(static_cast<std::size_t>(std::max(1.0f, sampleRate * seconds)), 0.0f);
        index = 0;
    }
    void reset() {
        std::fill(line.begin(), line.end(), 0.0f);
        index = 0;
    }
    float process(float x) {
        if (line.empty()) return x;
        const float delayed = line[index];
        line[index] = x;
        index = (index + 1) % line.size();
        return delayed;
    }
};

struct Reverb {
    static constexpr int kCombCount = 8;
    struct Comb {
        std::vector<float> line;
        std::size_t index = 0;
        float feedback = 0.75f;
        float damp = 0.0f;
        void set(float sampleRate, float seconds, float feedbackValue) {
            line.assign(static_cast<std::size_t>(sampleRate * seconds), 0.0f);
            index = 0;
            feedback = feedbackValue;
            damp = 0.0f;
        }
        float process(float x) {
            const float delayed = line[index];
            damp += 0.28f * (delayed - damp);
            line[index] = x + damp * feedback;
            index = (index + 1) % line.size();
            return delayed;
        }
    };
    std::array<std::array<Comb, kCombCount>, 2> combs{};
    std::array<std::array<DelayLine, 3>, 2> allPass{};
    float sampleRate = 48000.0f;

    void set(float sr) {
        sampleRate = sr;
        const float base[kCombCount] = {
            0.0297f, 0.0371f, 0.0411f, 0.0437f, 0.0491f, 0.0537f, 0.0611f, 0.0667f
        };
        for (int channel = 0; channel < 2; ++channel) {
            for (int i = 0; i < kCombCount; ++i) {
                const float spread = channel == 0 ? 1.0f : 1.0137f;
                combs[channel][i].set(sr, base[i] * spread, 0.72f + i * 0.006f);
            }
            const float allPassDelays[3] = {0.005f, 0.0017f, 0.0005f};
            for (int i = 0; i < 3; ++i) allPass[channel][i].set(sr, allPassDelays[i]);
        }
    }

    void reset() {
        for (auto &channel : combs) {
            for (auto &comb : channel) {
                std::fill(comb.line.begin(), comb.line.end(), 0.0f);
                comb.index = 0;
                comb.damp = 0.0f;
            }
        }
        for (auto &channel : allPass) for (auto &delay : channel) delay.reset();
    }

    std::array<float, 2> process(float left, float right) {
        const float input[2] = {(left + right) * 0.35f, (left + right) * 0.35f};
        std::array<float, 2> result{};
        for (int channel = 0; channel < 2; ++channel) {
            float sum = 0.0f;
            for (auto &comb : combs[channel]) sum += comb.process(input[channel]);
            sum /= static_cast<float>(kCombCount);
            for (auto &delay : allPass[channel]) {
                const float delayed = delay.process(sum);
                delay.line[delay.index == 0 ? delay.line.size() - 1 : delay.index - 1] = sum + delayed;
                sum = delayed - sum;
            }
            result[channel] = sum;
        }
        return result;
    }
};

struct LinearPhaseEq {
    struct Channel {
        std::vector<std::complex<float>> spectrum;
        std::vector<float> overlap;
        explicit Channel() : spectrum(kFirTaps * 2), overlap(kFirTaps * 2, 0.0f) {
            for (auto &value : spectrum) value = 0.0f;
        }
        void reset() {
            std::fill(overlap.begin(), overlap.end(), 0.0f);
        }
    };
    std::vector<float> kernel;
    std::vector<std::complex<float>> kernelSpectrum;
    std::array<Channel, 2> channels;
    Fft fft{kFirTaps * 2};

    LinearPhaseEq() : kernel(kFirTaps, 0.0f), kernelSpectrum(kFirTaps * 2) {}

    void design(const std::array<Biquad, kBandCount> &eq,
                const std::array<Biquad, 8> &tone,
                const std::array<float, kBandCount> &gains,
                const std::array<float, kBandCount> &qValues,
                float sampleRate) {
        const float center = (static_cast<float>(kFirTaps) - 1.0f) * 0.5f;
        const float halfWidth = (static_cast<float>(kFirTaps) - 1.0f) * 0.5f;
        const float beta = 8.6f;
        const float i0Beta = besselI0(beta);
        for (std::size_t k = 0; k < kFirTaps * 2; ++k) {
            const float w = kTwoPi * static_cast<float>(k) / static_cast<float>(kFirTaps * 2);
            std::complex<float> response(1.0f, 0.0f);
            if (std::any_of(gains.begin(), gains.end(), [](float gain) { return std::abs(gain) > 1.0e-6f; }) ||
                std::any_of(tone.begin(), tone.end(), [](const Biquad &b) {
                    return std::abs(b.b0 - 1.0f) > 1.0e-7f || std::abs(b.b1) > 1.0e-7f;
                })) {
                for (int band = 0; band < kBandCount; ++band) {
                    if (std::abs(gains[band]) > 1.0e-6f) response *= eq[band].response(w);
                }
                for (const auto &filter : tone) response *= filter.response(w);
            }
            // Undo the e^(-j*w*(N-1)/2) introduced by the inverse FFT bin layout.
            response *= std::polar(1.0f, w * center);
            kernelSpectrum[k] = response;
        }
        kernelSpectrum[0] = std::complex<float>(kernelSpectrum[0].real(), 0.0f);
        kernelSpectrum[kFirTaps] = std::complex<float>(kernelSpectrum[kFirTaps].real(), 0.0f);
        auto bins = kernelSpectrum;
        fft.transform(bins, true);
        for (std::size_t n = 0; n < kFirTaps; ++n) {
            const float normalized = (static_cast<float>(n) - center) / halfWidth;
            const float window = besselI0(beta * std::sqrt(std::max(0.0f, 1.0f - normalized * normalized))) / i0Beta;
            kernel[n] = bins[n].real() * window;
        }
        kernelSpectrum.assign(kFirTaps * 2, std::complex<float>(0.0f, 0.0f));
        for (std::size_t n = 0; n < kFirTaps; ++n) kernelSpectrum[n] = kernel[n];
        fft.transform(kernelSpectrum, false);
        reset();
        (void)sampleRate;
    }

    void reset() { for (auto &channel : channels) channel.reset(); }

    void process(const float *input, float *output, std::size_t frames, int channel) {
        auto &state = channels[channel];
        std::size_t offset = 0;
        while (offset < frames) {
            const std::size_t count = std::min(kFirBlock, frames - offset);
            std::fill(state.spectrum.begin(), state.spectrum.end(), std::complex<float>(0.0f, 0.0f));
            for (std::size_t i = 0; i < count; ++i) state.spectrum[i] = input[offset + i];
            fft.transform(state.spectrum, false);
            for (std::size_t k = 0; k < kFirTaps * 2; ++k) {
                state.spectrum[k] *= kernelSpectrum[k];
            }
            fft.transform(state.spectrum, true);
            for (std::size_t i = 0; i < count; ++i) {
                output[offset + i] = state.spectrum[i].real() + state.overlap[i];
            }
            // Retain the N-1 sample convolution tail for the next OLA block.
            for (std::size_t i = count; i < kFirTaps * 2; ++i) {
                state.overlap[i] = static_cast<float>(state.spectrum[i].real());
            }
            for (std::size_t i = 0; i < count; ++i) state.overlap[i] = 0.0f;
            offset += count;
        }
    }
};

struct DynamicEq {
    // Two cascaded Butterworth low-pass sections form LR-4 crossovers.
    // Adjacent low-pass differences give 31 bands that sum exactly to unity
    // when all dynamic gains are 0 dB.
    struct Split {
        std::array<Biquad, kBandCount + 1> first{};
        std::array<Biquad, kBandCount + 1> second{};
    };
    std::array<Split, 2> splits{};
    std::array<Biquad, kBandCount> detectors{};
    std::array<float, kBandCount> reductionDb{};
    std::array<float, kBandCount> crossovers{};

    void configure(float sampleRate, const std::array<float, kBandCount> &qValues) {
        crossovers[0] = 20.0f;
        for (int i = 1; i < kBandCount; ++i) {
            crossovers[i] = std::sqrt(kFrequencies[i - 1] * kFrequencies[i]);
        }
        crossovers[kBandCount] = std::min(20000.0f, sampleRate * 0.48f);
        for (int channel = 0; channel < 2; ++channel) {
            for (int i = 0; i <= kBandCount; ++i) {
                splits[channel].first[i].lowPass(crossovers[i], 0.70710678f, sampleRate);
                splits[channel].second[i].lowPass(crossovers[i], 0.70710678f, sampleRate);
            }
        }
        for (int i = 0; i < kBandCount; ++i) {
            detectors[i].bandPass(kFrequencies[i], clampf(qValues[i], 0.5f, 4.0f), sampleRate);
        }
        reset();
    }

    void reset() {
        for (auto &split : splits) {
            for (auto &filter : split.first) filter.reset();
            for (auto &filter : split.second) filter.reset();
        }
        for (auto &filter : detectors) filter.reset();
        reductionDb.fill(0.0f);
    }

    void process(float &left, float &right, float sampleRate,
                 float thresholdDb, float ratio, float attackMs, float releaseMs) {
        std::array<float, kBandCount + 1> lowLeft{}, lowRight{};
        for (int i = 0; i <= kBandCount; ++i) {
            lowLeft[i] = splits[0].second[i].process(splits[0].first[i].process(left));
            lowRight[i] = splits[1].second[i].process(splits[1].first[i].process(right));
        }
        const float mono = (left + right) * 0.5f;
        const float attackCoefficient = std::exp(-1.0f / (sampleRate * std::max(0.1f, attackMs) * 0.001f));
        const float releaseCoefficient = std::exp(-1.0f / (sampleRate * std::max(1.0f, releaseMs) * 0.001f));
        left = right = 0.0f;
        for (int i = 0; i < kBandCount; ++i) {
            const float detected = detectors[i].process(mono);
            const float detectorDb = gainToDb(std::abs(detected));
            const float over = detectorDb - thresholdDb;
            const float targetDb = over > 0.0f
                ? std::max(-30.0f, (1.0f / std::max(1.0f, ratio) - 1.0f) * over)
                : 0.0f;
            const float coefficient = targetDb < reductionDb[i] ? attackCoefficient : releaseCoefficient;
            reductionDb[i] = targetDb + coefficient * (reductionDb[i] - targetDb);
            const float gain = dbToGain(clampf(reductionDb[i], -30.0f, 0.0f));
            const float bandLeft = lowLeft[i] - lowLeft[i + 1];
            const float bandRight = lowRight[i] - lowRight[i + 1];
            left += bandLeft * gain;
            right += bandRight * gain;
        }
    }
};

struct Dsp {
    float sampleRate = 48000.0f;
    std::array<Biquad, kBandCount> eq{};
    std::array<Biquad, 8> tone{};
    Compressor effectCompressor;
    Compressor loudnessCompressor;
    Biquad deEsserDetector;
    float deEsserEnvelopeDb = 0.0f;
    Biquad sideHighPass;
    Biquad monoLowPass;
    Biquad softLowPass;
    Limiter limiter;
    Reverb reverb;
    std::array<DelayLine, 2> surroundDelay{};
    std::array<DelayLine, 2> ambienceDelay{};
    DynamicEq dynamicEq;
    LinearPhaseEq linearEq;
    std::vector<float> scratchLeft;
    std::vector<float> scratchRight;
    std::array<float, kParamCount> params{};

    explicit Dsp(float sr) : scratchLeft(4096), scratchRight(4096) {
        params.fill(0.0f);
        for (int i = 0; i < kBandCount; ++i) params[kQOffset + i] = 1.4f;
        params[kDynamicThreshold] = -30.0f;
        params[kDynamicRatio] = 6.0f;
        params[kLeftGain] = params[kRightGain] = 1.0f;
        params[kLinearPhaseEnabled] = 0.0f;
        params[kDynamicAttack] = 5.0f;
        params[kDynamicRelease] = 180.0f;
        params[kLimiterEnabled] = 1.0f;
        params[kLimiterThreshold] = -1.0f;
        params[kLimiterRelease] = 80.0f;
        setSampleRate(sr);
        configure(params);
    }

    static std::array<float, kParamCount> sanitize(const std::array<float, kParamCount> &input) {
        auto p = input;
        for (int i = 0; i < kBandCount; ++i) {
            p[kGainOffset + i] = clampf(finiteOr(p[kGainOffset + i]), -24.0f, 24.0f);
            p[kQOffset + i] = clampf(finiteOr(p[kQOffset + i], 1.4f), 0.3f, 10.0f);
        }
        for (int i = 0; i < kEffectCount; ++i) {
            const float maximum = i == 16 ? 300.0f : (i == 17 ? 100.0f : 500.0f);
            p[kEffectOffset + i] = clampf(finiteOr(p[kEffectOffset + i]), 0.0f, maximum);
        }
        for (int i : {kEqEnabled, kSoftMode, kDynamicEqEnabled, kSurroundEnabled,
                      kSplitEnabled, kLinearPhaseEnabled, kMidSideEnabled, kLimiterEnabled}) {
            p[i] = finiteOr(p[i]) > 0.5f ? 1.0f : 0.0f;
        }
        p[kDynamicThreshold] = clampf(finiteOr(p[kDynamicThreshold], -30.0f), -90.0f, 0.0f);
        p[kDynamicRatio] = clampf(finiteOr(p[kDynamicRatio], 6.0f), 1.0f, 20.0f);
        p[kChannelMode] = std::floor(clampf(finiteOr(p[kChannelMode]), 0.0f, 2.0f) + 0.5f);
        p[kLeftGain] = clampf(finiteOr(p[kLeftGain], 1.0f), 0.0f, 2.0f);
        p[kRightGain] = clampf(finiteOr(p[kRightGain], 1.0f), 0.0f, 2.0f);
        p[kDynamicAttack] = clampf(finiteOr(p[kDynamicAttack], 5.0f), 0.1f, 1000.0f);
        p[kDynamicRelease] = clampf(finiteOr(p[kDynamicRelease], 180.0f), 1.0f, 2000.0f);
        p[kLimiterThreshold] = clampf(finiteOr(p[kLimiterThreshold], -1.0f), -30.0f, 0.0f);
        p[kLimiterRelease] = clampf(finiteOr(p[kLimiterRelease], 80.0f), 1.0f, 2000.0f);
        return p;
    }

    void setSampleRate(float sr) {
        sampleRate = clampf(sr, 8000.0f, 384000.0f);
        reverb.set(sampleRate);
        for (auto &delay : surroundDelay) delay.set(sampleRate, 0.011f);
        for (auto &delay : ambienceDelay) delay.set(sampleRate, 0.017f);
        sideHighPass.highPass(120.0f, 0.70710678f, sampleRate);
        monoLowPass.lowPass(120.0f, 0.70710678f, sampleRate);
        softLowPass.lowPass(std::min(16000.0f, sampleRate * 0.45f), 0.70710678f, sampleRate);
        deEsserDetector.highPass(4500.0f, 0.70710678f, sampleRate);
        effectCompressor.reset();
        loudnessCompressor.reset();
        limiter.reset();
        deEsserEnvelopeDb = 0.0f;
        configure(params);
    }

    void configure(const std::array<float, kParamCount> &input) {
        params = sanitize(input);
        std::array<float, kBandCount> gains{};
        std::array<float, kBandCount> qValues{};
        const bool eqOn = params[kEqEnabled] > 0.5f;
        for (int i = 0; i < kBandCount; ++i) {
            gains[i] = eqOn ? params[kGainOffset + i] : 0.0f;
            qValues[i] = params[kQOffset + i];
            eq[i].peak(kFrequencies[i], qValues[i], gains[i], sampleRate);
        }
        // Effect order is the native 18-value EffectCatalog order.
        const auto effect = [&](int index) { return params[kEffectOffset + index] / 100.0f; };
        tone[0].shelf(100.0f, 0.70710678f, 24.0f * effect(0), sampleRate, false);
        tone[1].peak(80.0f, 1.0f, 20.0f * effect(1), sampleRate);
        tone[2].peak(250.0f, 0.8f, 15.0f * effect(2), sampleRate);
        tone[3].peak(2000.0f, 1.2f, 18.0f * effect(3), sampleRate);
        tone[4].peak(4000.0f, 1.0f, 18.0f * effect(4), sampleRate);
        tone[5].shelf(10000.0f, 0.70710678f, 18.0f * effect(5), sampleRate, true);
        tone[6].shelf(6000.0f, 0.70710678f, 20.0f * effect(6), sampleRate, true);
        tone[7].shelf(5000.0f, 0.70710678f, -12.0f * effect(14), sampleRate, true);
        effectCompressor.thresholdDb = -40.0f + 40.0f * effect(7);
        effectCompressor.ratio = 1.0f + 19.0f * effect(7);
        effectCompressor.attackMs = 3.0f;
        effectCompressor.releaseMs = 220.0f;
        loudnessCompressor.thresholdDb = -24.0f + 18.0f * effect(15);
        loudnessCompressor.ratio = 1.0f + 7.0f * effect(15);
        loudnessCompressor.attackMs = 10.0f;
        loudnessCompressor.releaseMs = 250.0f;
        limiter.enabled = params[kLimiterEnabled] > 0.5f;
        limiter.thresholdDb = params[kLimiterThreshold];
        limiter.releaseMs = params[kLimiterRelease];
        dynamicEq.configure(sampleRate, qValues);
        linearEq.design(eq, tone, gains, qValues, sampleRate);
        effectCompressor.reset();
        loudnessCompressor.reset();
        limiter.reset();
        deEsserEnvelopeDb = 0.0f;
    }

    void process(const float *input, float *output, std::size_t frames) {
        if (frames > scratchLeft.size()) {
            scratchLeft.resize(frames);
            scratchRight.resize(frames);
        }
        for (std::size_t i = 0; i < frames; ++i) {
            scratchLeft[i] = finiteOr(input[i * 2]);
            scratchRight[i] = finiteOr(input[i * 2 + 1]);
        }
        const bool linear = params[kLinearPhaseEnabled] > 0.5f;
        if (linear) {
            linearEq.process(scratchLeft.data(), scratchLeft.data(), frames, 0);
            linearEq.process(scratchRight.data(), scratchRight.data(), frames, 1);
        } else if (params[kEqEnabled] > 0.5f) {
            for (std::size_t i = 0; i < frames; ++i) {
                for (int band = 0; band < kBandCount; ++band) {
                    scratchLeft[i] = eq[band].process(scratchLeft[i]);
                    scratchRight[i] = eq[band].process(scratchRight[i]);
                }
            }
        }
        if (params[kDynamicEqEnabled] > 0.5f && params[kDynamicRatio] > 1.001f) {
            for (std::size_t i = 0; i < frames; ++i) {
                dynamicEq.process(scratchLeft[i], scratchRight[i], sampleRate,
                                  params[kDynamicThreshold], params[kDynamicRatio],
                                  params[kDynamicAttack], params[kDynamicRelease]);
            }
        }
        const auto effect = [&](int index) { return params[kEffectOffset + index] / 100.0f; };
        const float reverbWet = 0.55f * effect(10);
        const float surroundWet = params[kSurroundEnabled] > 0.5f ? 0.38f * effect(9) : 0.0f;
        const float ambienceWet = 0.35f * effect(8);
        const float harmonic = 2.0f * effect(12);
        const float tubeDrive = 1.0f + 4.0f * effect(13);
        const float tubeNorm = std::tanh(tubeDrive);
        const float harmonicWet = 0.35f * effect(12);
        const float tubeWet = 0.45f * effect(13);
        const bool soft = params[kSoftMode] > 0.5f;
        const float deEsserAmount = effect(14);
        const float loudnessAmount = effect(15);
        for (std::size_t i = 0; i < frames; ++i) {
            float left = scratchLeft[i];
            float right = scratchRight[i];
            for (const auto &filter : tone) {
                left = filter.process(left);
                right = filter.process(right);
            }
            if (effect(7) > 0.0f) {
                const float gain = effectCompressor.gain(std::max(std::abs(left), std::abs(right)), sampleRate);
                left *= gain;
                right *= gain;
            }
            if (deEsserAmount > 0.0f) {
                const float high = deEsserDetector.process((left + right) * 0.5f);
                const float target = std::min(0.0f, -18.0f - gainToDb(std::abs(high)));
                const float coefficient = std::exp(-1.0f / (sampleRate * 0.003f));
                deEsserEnvelopeDb = target + coefficient * (deEsserEnvelopeDb - target);
                const float gain = dbToGain(clampf(deEsserEnvelopeDb, -24.0f, 0.0f));
                left *= gain;
                right *= gain;
            }
            if (loudnessAmount > 0.0f) {
                const float gain = loudnessCompressor.gain(std::max(std::abs(left), std::abs(right)), sampleRate);
                const float makeup = 1.0f + 0.25f * loudnessAmount;
                left *= gain * makeup;
                right *= gain * makeup;
            }
            if (reverbWet > 0.0f) {
                const auto wet = reverb.process(left, right);
                left += wet[0] * reverbWet;
                right += wet[1] * reverbWet;
            }
            if (surroundWet > 0.0f) {
                const float delayedLeft = surroundDelay[0].process(right);
                const float delayedRight = surroundDelay[1].process(left);
                left += delayedLeft * surroundWet;
                right += delayedRight * surroundWet;
            }
            if (ambienceWet > 0.0f) {
                const float delayedLeft = ambienceDelay[0].process(right);
                const float delayedRight = ambienceDelay[1].process(left);
                left += delayedLeft * ambienceWet;
                right += delayedRight * ambienceWet;
            }
            if (harmonicWet > 0.0f) {
                left += harmonicWet * (left + harmonic * left * left * left);
                right += harmonicWet * (right + harmonic * right * right * right);
            }
            if (tubeWet > 0.0f) {
                left += tubeWet * ((tubeDrive * std::tanh(left * tubeDrive) / tubeNorm) - left);
                right += tubeWet * ((tubeDrive * std::tanh(right * tubeDrive) / tubeNorm) - right);
            }
            if (soft) {
                // softMode is timbre only; it never changes FIR design or claims
                // linear-phase operation.
                left = std::tanh(left * 1.15f) / std::tanh(1.15f);
                right = std::tanh(right * 1.15f) / std::tanh(1.15f);
                left = softLowPass.process(left);
                right = softLowPass.process(right);
            }
            if (params[kMidSideEnabled] > 0.5f) {
                float mid = (left + right) * 0.5f;
                float side = (left - right) * 0.5f;
                const float width = effect(11);
                const float midRatio = 1.0f + 0.35f * (width - 0.5f);
                const float sideRatio = 0.15f + 1.70f * width;
                mid *= midRatio;
                side = sideHighPass.process(side * sideRatio);
                if (params[kSplitEnabled] < 0.5f) {
                    // Restore controlled mono below 120 Hz instead of allowing
                    // an out-of-phase, boosted sub-bass component.
                    mid += 0.5f * monoLowPass.process((left + right) * 0.5f);
                }
                left = mid + side;
                right = mid - side;
            } else if (effect(11) > 0.0f && params[kSplitEnabled] < 0.5f) {
                // The widener also works independently, using a restrained
                // stereo side component. Full M/S bass control requires M/S on.
                const float mid = (left + right) * 0.5f;
                const float side = (left - right) * 0.5f * (0.5f + effect(11));
                left = mid + side;
                right = mid - side;
            }
            left *= params[kLeftGain];
            right *= params[kRightGain];
            const float limitGain = limiter.gain(left, right, sampleRate);
            left *= limitGain;
            right *= limitGain;
            const float outputGain = params[kEffectOffset + 16] / 100.0f;
            left *= outputGain;
            right *= outputGain;
            const float balance = clampf(params[kEffectOffset + 17], 0.0f, 100.0f);
            if (params[kSplitEnabled] < 0.5f && std::abs(balance - 50.0f) > 0.01f) {
                const float pan = (balance - 50.0f) / 50.0f;
                const float angle = (pan + 1.0f) * kPi * 0.25f;
                left *= std::cos(angle);
                right *= std::sin(angle);
            }
            if (params[kChannelMode] == 1.0f) right = 0.0f;
            if (params[kChannelMode] == 2.0f) left = 0.0f;
            output[i * 2] = finiteOr(left);
            output[i * 2 + 1] = finiteOr(right);
        }
    }
};

struct PcmRing {
    std::mutex mutex;
    std::vector<float> storage;
    std::size_t capacity = 0;
    int64_t readFrame = 0;
    int64_t writeFrame = 0;

    void initialize(int sourceRate) {
        capacity = static_cast<std::size_t>(clampf(static_cast<float>(sourceRate), 8000.0f, 384000.0f) * 8.0f);
        storage.assign(capacity * 2, 0.0f);
        readFrame = writeFrame = 0;
    }

    void clearAt(int64_t frame) {
        readFrame = writeFrame = frame;
    }

    bool feed(const float *samples, std::size_t frames, int channels) {
        if (writeFrame < readFrame) writeFrame = readFrame;
        if (frames > static_cast<std::size_t>(std::numeric_limits<int64_t>::max() - writeFrame)) return false;
        for (std::size_t i = 0; i < frames; ++i) {
            const int64_t frame = writeFrame + static_cast<int64_t>(i);
            if (frame - readFrame >= static_cast<int64_t>(capacity)) return false;
            const std::size_t index = static_cast<std::size_t>(frame % static_cast<int64_t>(capacity)) * 2;
            const float left = samples[i * channels];
            const float right = channels == 2 ? samples[i * channels + 1] : left;
            storage[index] = finiteOr(left);
            storage[index + 1] = finiteOr(right);
        }
        writeFrame += static_cast<int64_t>(frames);
        return true;
    }

    bool read(int64_t frame, std::array<float, 2> &result) {
        if (capacity == 0 || frame < readFrame || frame >= writeFrame) return false;
        const std::size_t index = static_cast<std::size_t>(frame % static_cast<int64_t>(capacity)) * 2;
        result = {storage[index], storage[index + 1]};
        readFrame = frame + 1;
        return true;
    }

    int buffered() const {
        return static_cast<int>(std::max<int64_t>(0, std::min<int64_t>(capacity, writeFrame - readFrame)));
    }
};

class Engine : public oboe::AudioStreamDataCallback {
public:
    std::mutex audioMutex;
    std::array<float, kParamCount> params{};
    std::atomic<float> volume{1.0f};
    std::atomic<bool> loop{false};
    std::atomic<int64_t> duration{0};
    float deviceSampleRate = 48000.0f;
    int sourceRate = 44100;
    int sourceChannels = 2;
    uint64_t configVersion = 0;
    uint64_t appliedVersion = 0;
    bool dspNeedsReset = true;
    double sourcePosition = 0.0;
    PcmRing ring;
    Resampler playbackResampler;
    Resampler truePeakResampler;
    Dsp dsp;
    std::array<float, kHistoryFrames * 2> history{};
    std::size_t historyPosition = 0;
    std::size_t historyCount = 0;
    std::array<float, kMeterCount> meters{};
    Biquad kShelf;
    Biquad kHighPass;
    float meterSquareSum = 0.0f;
    float meterSamplePeak = 0.0f;
    float meterTruePeak = 0.0f;
    float kWeightedSquare = 0.0f;
    int64_t meterFrames = 0;
    int64_t truePeakFrame = 0;

    explicit Engine(float sampleRate)
        : deviceSampleRate(sampleRate), dsp(sampleRate) {
        ring.initialize(sourceRate);
        playbackResampler.setRates(static_cast<float>(sourceRate), sampleRate);
        truePeakResampler.setRates(sampleRate, sampleRate * 4.0f);
        kShelf.shelf(1681.974450955533f, 0.7071752369554196f, 3.999843853973347f, sampleRate, true);
        kHighPass.highPass(38.13547087602444f, 0.5003270373238773f, sampleRate);
    }

    ~Engine() override { close(); }

    bool open() {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setSampleRate(static_cast<int32_t>(deviceSampleRate))
            ->setDataCallback(this);
        oboe::AudioStream *rawStream = nullptr;
        const oboe::Result result = builder.openStream(&rawStream);
        stream.reset(rawStream);
        if (result == oboe::Result::OK && stream) {
            deviceSampleRate = static_cast<float>(stream->getSampleRate());
            dsp.setSampleRate(deviceSampleRate);
            playbackResampler.setRates(static_cast<float>(sourceRate), deviceSampleRate);
            truePeakResampler.setRates(deviceSampleRate, deviceSampleRate * 4.0f);
            kShelf.shelf(1681.974450955533f, 0.7071752369554196f, 3.999843853973347f, deviceSampleRate, true);
            kHighPass.highPass(38.13547087602444f, 0.5003270373238773f, deviceSampleRate);
            appliedVersion = 0;
            dspNeedsReset = true;
        }
        return result == oboe::Result::OK && stream != nullptr;
    }

    bool start() {
        if (!stream && !open()) return false;
        if (stream->getState() == oboe::AudioStreamState::Paused) oboe::setStreamPerformanceMode(stream.get());
        return stream->requestStart() == oboe::Result::OK;
    }

    void pause() { if (stream) stream->requestPause(); }
    void close() {
        if (stream) {
            stream->stop();
            stream->close();
            stream.reset();
        }
    }
    bool isPlaying() const {
        return stream && stream->getState() == oboe::AudioStreamState::Started;
    }

    void setStreamInfo(int rate, int channels) {
        std::lock_guard<std::mutex> lock(audioMutex);
        sourceRate = static_cast<int>(clampf(static_cast<float>(rate), 8000.0f, 384000.0f));
        sourceChannels = channels == 1 ? 1 : 2;
        ring.initialize(sourceRate);
        sourcePosition = 0.0;
        playbackResampler.setRates(static_cast<float>(sourceRate), deviceSampleRate);
        resetStateLocked();
    }

    void feed(const float *samples, std::size_t frames, int channels) {
        std::lock_guard<std::mutex> lock(audioMutex);
        // On overflow, do not overwrite unheard audio or corrupt the timeline.
        ring.feed(samples, frames, channels == 1 ? 1 : 2);
    }

    void clearBuffer() {
        std::lock_guard<std::mutex> lock(audioMutex);
        ring.clearAt(static_cast<int64_t>(std::floor(sourcePosition)));
        playbackResampler.reset();
    }

    void seek(int64_t absoluteFrame) {
        std::lock_guard<std::mutex> lock(audioMutex);
        const int64_t total = duration.load(std::memory_order_relaxed);
        const int64_t frame = total > 0
            ? std::max<int64_t>(0, std::min<int64_t>(absoluteFrame, total))
            : std::max<int64_t>(0, absoluteFrame);
        sourcePosition = static_cast<double>(frame);
        ring.clearAt(frame);
        resetStateLocked();
    }

    void syncDspLocked() {
        if (appliedVersion != configVersion) {
            dsp.configure(params);
            appliedVersion = configVersion;
            dspNeedsReset = false;
        } else if (dspNeedsReset) {
            dsp.configure(params);
            dspNeedsReset = false;
        }
    }

    void resetStateLocked() {
        playbackResampler.reset();
        truePeakResampler.reset();
        truePeakFrame = 0;
        dsp.configure(params);
        kShelf.reset();
        kHighPass.reset();
        historyPosition = historyCount = 0;
        meterSquareSum = 0.0f;
        meterSamplePeak = 0.0f;
        meterTruePeak = 0.0f;
        kWeightedSquare = 0.0f;
        meterFrames = 0;
        meters.fill(0.0f);
        appliedVersion = configVersion;
    }

    void pushHistory(float left, float right) {
        history[historyPosition * 2] = left;
        history[historyPosition * 2 + 1] = right;
        historyPosition = (historyPosition + 1) % kHistoryFrames;
        historyCount = std::min<std::size_t>(kHistoryFrames, historyCount + 1);
    }

    void updateMeters(float left, float right) {
        const float samplePeak = std::max(std::abs(left), std::abs(right));
        meterSamplePeak = std::max(meterSamplePeak, samplePeak);
        meterSquareSum += left * left + right * right;
        ++meterFrames;
        const std::array<float, 2> meterInput{left, right};
        truePeakResampler.advanceTo(truePeakFrame++, meterInput.data());
        // Four phases per input sample, using the same Kaiser-windowed sinc
        // tables as the audio resampler, give an intersample-peak estimate.
        for (int phase = 0; phase < 4; ++phase) {
            const auto over = truePeakResampler.sample(static_cast<double>(truePeakResampler.lastFrame) +
                                                        static_cast<double>(phase) / 4.0);
            meterTruePeak = std::max(meterTruePeak, std::max(std::abs(over[0]), std::abs(over[1])));
        }
        const float filteredLeft = kHighPass.process(kShelf.process(left));
        const float filteredRight = kHighPass.process(kShelf.process(right));
        kWeightedSquare += filteredLeft * filteredLeft + filteredRight * filteredRight;
        if (meterFrames >= 4096) commitMeters();
    }

    void commitMeters() {
        if (meterFrames > 0) {
            meters[0] = meterSamplePeak;
            meters[1] = meterTruePeak;
            const float meanSquare = meterSquareSum / static_cast<float>(meterFrames * 2);
            meters[2] = 20.0f * std::log10(std::max(meanSquare, 1.0e-12f));
            const float weightedMean = kWeightedSquare / static_cast<float>(meterFrames * 2);
            meters[3] = -0.691f + 10.0f * std::log10(std::max(weightedMean, 1.0e-12f));
        }
        meters[4] = dsp.limiter.lastReductionDb;
        meterSquareSum = kWeightedSquare = 0.0f;
        meterSamplePeak = meterTruePeak = 0.0f;
        meterFrames = 0;
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) override {
        std::lock_guard<std::mutex> lock(audioMutex);
        auto *output = static_cast<float *>(audioData);
        syncDspLocked();
        const int outputFrames = std::max(0, numFrames);
        std::vector<float> input(static_cast<std::size_t>(outputFrames) * 2, 0.0f);
        std::vector<float> processed(static_cast<std::size_t>(outputFrames) * 2, 0.0f);
        const double step = static_cast<double>(sourceRate) / static_cast<double>(stream->getSampleRate());
        for (int i = 0; i < outputFrames; ++i) {
            const double position = sourcePosition + static_cast<double>(i) * step;
            const int64_t frame = static_cast<int64_t>(std::floor(position));
            std::array<float, 2> sample{};
            const bool available = ring.read(frame, sample);
            playbackResampler.advanceTo(frame, available ? sample.data() : nullptr);
            const auto interpolated = available ? playbackResampler.sample(position)
                                                : std::array<float, 2>{0.0f, 0.0f};
            input[static_cast<std::size_t>(i) * 2] = interpolated[0];
            input[static_cast<std::size_t>(i) * 2 + 1] = interpolated[1];
        }
        dsp.process(input.data(), processed.data(), static_cast<std::size_t>(outputFrames));
        const float gain = volume.load(std::memory_order_relaxed);
        for (int i = 0; i < outputFrames; ++i) {
            const float left = finiteOr(processed[static_cast<std::size_t>(i) * 2] * gain);
            const float right = finiteOr(processed[static_cast<std::size_t>(i) * 2 + 1] * gain);
            output[static_cast<std::size_t>(i) * 2] = left;
            output[static_cast<std::size_t>(i) * 2 + 1] = right;
            updateMeters(left, right);
            pushHistory(left, right);
        }
        // Silence/underrun is deliberately not Stop. Kotlin owns track end.
        sourcePosition += step * outputFrames;
        return oboe::DataCallbackResult::Continue;
    }

private:
    std::unique_ptr<oboe::AudioStream> stream;
};

std::unique_ptr<Engine> gEngine;
std::mutex gEngineMutex;

Engine *engineFrom(jlong handle) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    return handle != 0 && gEngine && reinterpret_cast<Engine *>(handle) == gEngine.get() ? gEngine.get() : nullptr;
}

std::vector<float> readArray(JNIEnv *env, jfloatArray input) {
    if (input == nullptr) return {};
    const jsize length = env->GetArrayLength(input);
    if (length <= 0) return {};
    std::vector<float> result(static_cast<std::size_t>(length));
    env->GetFloatArrayRegion(input, 0, length, result.data());
    return result;
}

jfloatArray floatArray(JNIEnv *env, const float *values, std::size_t count) {
    if (count > static_cast<std::size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(count));
    if (result != nullptr && count > 0) env->SetFloatArrayRegion(result, 0, static_cast<jsize>(count), values);
    return result;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeCreate(JNIEnv *, jobject, jint sampleRate) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    if (gEngine) return 0;
    try {
        auto engine = std::make_unique<Engine>(static_cast<float>(sampleRate > 0 ? sampleRate : 48000));
        if (!engine->open()) return 0;
        Engine *pointer = engine.get();
        gEngine = std::move(engine);
        return reinterpret_cast<jlong>(pointer);
    } catch (...) {
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeDestroy(JNIEnv *, jobject, jlong handle) {
    std::lock_guard<std::mutex> lock(gEngineMutex);
    if (handle != 0 && gEngine && reinterpret_cast<Engine *>(handle) == gEngine.get()) gEngine.reset();
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeSetStreamInfo(JNIEnv *, jobject, jlong handle,
                                                           jint sourceRate, jint channels) {
    if (auto *engine = engineFrom(handle)) engine->setStreamInfo(sourceRate, channels);
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeFeedPcm(JNIEnv *env, jobject, jlong handle,
                                                      jfloatArray samples, jint channels) {
    if (auto *engine = engineFrom(handle)) {
        const auto pcm = readArray(env, samples);
        const int count = channels == 1 ? 1 : 2;
        if (!pcm.empty() && pcm.size() % static_cast<std::size_t>(count) == 0) {
            engine->feed(pcm.data(), pcm.size() / static_cast<std::size_t>(count), count);
        }
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeBufferedFrames(JNIEnv *, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    if (!engine) return 0;
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    return engine->ring.buffered();
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeClearBuffer(JNIEnv *, jobject, jlong handle) {
    if (auto *engine = engineFrom(handle)) engine->clearBuffer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeSeek(JNIEnv *, jobject, jlong handle, jlong absoluteFrame) {
    if (auto *engine = engineFrom(handle)) engine->seek(absoluteFrame);
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeSetDuration(JNIEnv *, jobject, jlong handle, jlong durationFrames) {
    auto *engine = engineFrom(handle);
    if (engine) engine->duration.store(std::max<jlong>(0, durationFrames), std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeConfigure(JNIEnv *env, jobject, jlong handle, jfloatArray input) {
    auto *engine = engineFrom(handle);
    if (!engine) return;
    const auto params = readArray(env, input);
    if (params.size() != kParamCount) return;
    std::array<float, kParamCount> values{};
    std::copy(params.begin(), params.end(), values.begin());
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    engine->params = Dsp::sanitize(values);
    ++engine->configVersion;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativePlay(JNIEnv *, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    return engine && engine->start() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativePause(JNIEnv *, jobject, jlong handle) {
    if (auto *engine = engineFrom(handle)) engine->pause();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativePosition(JNIEnv *, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    if (!engine) return 0;
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    return static_cast<jlong>(std::max(0.0, std::floor(engine->sourcePosition)));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeDuration(JNIEnv *, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    return engine ? engine->duration.load(std::memory_order_relaxed) : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeIsPlaying(JNIEnv *, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    return engine && engine->isPlaying() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeSetLoop(JNIEnv *, jobject, jlong handle, jboolean enabled) {
    if (auto *engine = engineFrom(handle)) engine->loop.store(enabled == JNI_TRUE, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeSetVolume(JNIEnv *, jobject, jlong handle, jfloat volume) {
    if (auto *engine = engineFrom(handle)) engine->volume.store(clampf(finiteOr(volume, 1.0f), 0.0f, 1.0f));
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeMeters(JNIEnv *env, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    if (!engine) return nullptr;
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    engine->commitMeters();
    return floatArray(env, engine->meters.data(), kMeterCount);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeVisualization(JNIEnv *env, jobject, jlong handle) {
    auto *engine = engineFrom(handle);
    if (!engine) return nullptr;
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    constexpr int waveformBins = 128;
    constexpr int spectrumBins = 64;
    std::vector<float> result(waveformBins + spectrumBins, 0.0f);
    std::vector<std::complex<float>> spectrum(kHistoryFrames, std::complex<float>(0.0f, 0.0f));
    const std::size_t oldest = (engine->historyPosition + kHistoryFrames - engine->historyCount) % kHistoryFrames;
    for (std::size_t i = 0; i < engine->historyCount; ++i) {
        const std::size_t index = (oldest + i) % kHistoryFrames;
        const float left = engine->history[index * 2];
        const float right = engine->history[index * 2 + 1];
        const float mono = (left + right) * 0.5f;
        const int bin = static_cast<int>(i * waveformBins / kHistoryFrames);
        result[bin] = std::max(result[bin], std::abs(mono));
        const float window = 0.5f - 0.5f * std::cos(kTwoPi * static_cast<float>(i) /
                                                   static_cast<float>(kHistoryFrames - 1));
        spectrum[i] = mono * window;
    }
    Fft fft(kHistoryFrames);
    fft.transform(spectrum, false);
    const float nyquist = engine->deviceSampleRate * 0.5f;
    for (int i = 0; i < spectrumBins; ++i) {
        const float low = 20.0f * std::pow(1000.0f, static_cast<float>(i) / spectrumBins);
        const float high = 20.0f * std::pow(1000.0f, static_cast<float>(i + 1) / spectrumBins);
        const int first = std::max(1, static_cast<int>(low / nyquist * (kHistoryFrames / 2)));
        const int last = std::min(kHistoryFrames / 2 - 1,
                                  std::max(first, static_cast<int>(high / nyquist * (kHistoryFrames / 2))));
        float peak = 0.0f;
        for (int bin = first; bin <= last; ++bin) peak = std::max(peak, std::abs(spectrum[bin]) / kHistoryFrames);
        result[waveformBins + i] = std::min(1.0f, std::sqrt(peak * 4.0f));
    }
    return floatArray(env, result.data(), result.size());
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_eq_audio_audio_NativeEqEngine_nativeRenderBlock(JNIEnv *env, jobject, jlong handle,
                                                         jint sampleRate, jfloatArray input,
                                                         jlong startFrame) {
    auto *engine = engineFrom(handle);
    if (!engine || sampleRate < 8000 || sampleRate > 384000) return nullptr;
    const auto pcm = readArray(env, input);
    if (input == nullptr || pcm.empty()) {
        return input == nullptr ? nullptr : floatArray(env, nullptr, 0);
    }
    std::lock_guard<std::mutex> lock(engine->audioMutex);
    if (engine->sourceChannels == 1 && pcm.size() % 2 != 0) return nullptr;
    try {
        const std::size_t inputFrames = engine->sourceChannels == 1 ? pcm.size() : pcm.size() / 2;
        if (inputFrames > static_cast<std::size_t>(std::numeric_limits<int>::max())) return nullptr;
        const std::size_t outputFrames = static_cast<std::size_t>(std::ceil(
            static_cast<double>(inputFrames) * static_cast<double>(sampleRate) /
            static_cast<double>(engine->sourceRate)));
        if (outputFrames > static_cast<std::size_t>(std::numeric_limits<jsize>::max()) / 2) return nullptr;
        std::vector<float> output(outputFrames * 2, 0.0f);
        if (inputFrames > 0) {
            // A block is self-contained: phase starts at zero at every block.
            // startFrame locates the block but is never used for an old-style
            // whole-file seek or for touching the playback ring.
            (void)startFrame;
            Dsp renderDsp(static_cast<float>(sampleRate));
            renderDsp.configure(engine->params);
            Resampler renderResampler;
            renderResampler.setRates(static_cast<float>(engine->sourceRate), static_cast<float>(sampleRate));
            const double step = static_cast<double>(engine->sourceRate) / static_cast<double>(sampleRate);
            std::size_t inputIndex = 0;
            for (std::size_t i = 0; i < outputFrames; ++i) {
                const double sourcePosition = static_cast<double>(i) * step;
                const int64_t frame = static_cast<int64_t>(std::floor(sourcePosition));
                while (inputIndex <= static_cast<std::size_t>(frame) && inputIndex < inputFrames) {
                    std::array<float, 2> sample{};
                    if (engine->sourceChannels == 1) {
                        sample = {pcm[inputIndex], pcm[inputIndex]};
                    } else {
                        sample = {pcm[inputIndex * 2], pcm[inputIndex * 2 + 1]};
                    }
                    renderResampler.advanceTo(static_cast<int64_t>(inputIndex), sample.data());
                    ++inputIndex;
                }
                const auto sample = renderResampler.sample(sourcePosition);
                output[i * 2] = sample[0];
                output[i * 2 + 1] = sample[1];
            }
            renderDsp.process(output.data(), output.data(), outputFrames);
        }
        return floatArray(env, output.data(), output.size());
    } catch (const std::bad_alloc &) {
        return nullptr;
    }
}
