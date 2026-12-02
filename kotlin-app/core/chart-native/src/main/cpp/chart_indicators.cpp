#include <jni.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <limits>

namespace {

constexpr jsize kSeriesCount = 13;
constexpr jsize kMaxCandles = std::numeric_limits<jsize>::max() / (kSeriesCount * sizeof(jfloat));

template <typename Element, typename Array, auto Acquire, auto Release>
class ArrayElements {
public:
    ArrayElements(JNIEnv* env, Array array, jint releaseMode)
        : env_(env), array_(array), releaseMode_(releaseMode), elements_((env->*Acquire)(array, nullptr)) {}

    ~ArrayElements() {
        if (elements_ != nullptr) (env_->*Release)(array_, elements_, releaseMode_);
    }

    ArrayElements(const ArrayElements&) = delete;
    ArrayElements& operator=(const ArrayElements&) = delete;

    Element* get() const { return elements_; }

private:
    JNIEnv* env_;
    Array array_;
    jint releaseMode_;
    Element* elements_;
};

using FloatElements = ArrayElements<jfloat, jfloatArray,
    &JNIEnv::GetFloatArrayElements, &JNIEnv::ReleaseFloatArrayElements>;
using LongElements = ArrayElements<jlong, jlongArray,
    &JNIEnv::GetLongArrayElements, &JNIEnv::ReleaseLongArrayElements>;

void throwInvalidBuffers(JNIEnv* env) {
    jclass error = env->FindClass("java/lang/IllegalArgumentException");
    if (error == nullptr) return;
    if (!env->ExceptionCheck()) env->ThrowNew(error, "Invalid chart indicator buffer lengths");
    env->DeleteLocalRef(error);
}

void computeVwap(const jfloat* highs, const jfloat* lows, const jfloat* closes,
                 const jlong* volumes, jsize size, jfloat* result) {
    double cumulativeVolume = 0.0;
    double cumulativeValue = 0.0;
    for (jsize i = 0; i < size; ++i) {
        const double typicalPrice = (static_cast<double>(highs[i]) + lows[i] + closes[i]) / 3.0;
        cumulativeVolume += static_cast<double>(volumes[i]);
        cumulativeValue += typicalPrice * static_cast<double>(volumes[i]);
        result[i] = volumes[i] == 0 ? closes[i] : static_cast<jfloat>(cumulativeValue / cumulativeVolume);
    }
}

void computeSma(const jfloat* closes, jsize size, jsize period, jfloat* result) {
    double sum = 0.0;
    for (jsize i = 0; i < size; ++i) {
        sum += closes[i];
        if (i >= period) sum -= closes[i - period];
        if (i >= period - 1) result[i] = static_cast<jfloat>(sum / period);
    }
}

void computeBoll(const jfloat* closes, jsize size, jfloat* mid, jfloat* upper, jfloat* lower) {
    constexpr jsize period = 20;
    double sum = 0.0;
    for (jsize i = 0; i < size; ++i) {
        sum += closes[i];
        if (i >= period) sum -= closes[i - period];
        if (i < period - 1) continue;
        const double mean = sum / period;
        double squaredDeviation = 0.0;
        for (jsize sample = i - period + 1; sample <= i; ++sample) {
            const double difference = closes[sample] - mean;
            squaredDeviation += difference * difference;
        }
        const double width = 2.0 * std::sqrt(squaredDeviation / period);
        mid[i] = static_cast<jfloat>(mean);
        upper[i] = static_cast<jfloat>(mean + width);
        lower[i] = static_cast<jfloat>(mean - width);
    }
}

double advanceEma(double previous, double value, jsize index, jsize period) {
    if (index < period - 1) return previous + value;
    if (index == period - 1) return (previous + value) / period;
    return previous + (value - previous) * 2.0 / (period + 1);
}

void computeMacd(const jfloat* closes, jsize size, jfloat* dif, jfloat* dea, jfloat* hist) {
    constexpr jsize fastPeriod = 12;
    constexpr jsize slowPeriod = 26;
    constexpr jsize signalPeriod = 9;
    double fast = 0.0;
    double slow = 0.0;
    double signal = 0.0;
    for (jsize i = 0; i < size; ++i) {
        fast = advanceEma(fast, closes[i], i, fastPeriod);
        slow = advanceEma(slow, closes[i], i, slowPeriod);
        if (i < slowPeriod - 1) continue;
        const double difference = fast - slow;
        dif[i] = static_cast<jfloat>(difference);
        const jsize signalIndex = i - (slowPeriod - 1);
        signal = advanceEma(signal, difference, signalIndex, signalPeriod);
        if (signalIndex < signalPeriod - 1) continue;
        dea[i] = static_cast<jfloat>(signal);
        hist[i] = static_cast<jfloat>((difference - signal) * 2.0);
    }
}

void computeRsi(const jfloat* closes, jsize size, jsize period, jfloat* result) {
    double gain = 0.0;
    double loss = 0.0;
    for (jsize i = 1; i < size; ++i) {
        const double change = static_cast<double>(closes[i]) - closes[i - 1];
        const double up = std::max(change, 0.0);
        const double down = std::max(-change, 0.0);
        if (i <= period) {
            gain += up;
            loss += down;
            if (i < period) continue;
            gain /= period;
            loss /= period;
        } else {
            gain += (up - gain) / period;
            loss += (down - loss) / period;
        }
        const double movement = gain + loss;
        result[i] = movement == 0.0 ? 50.0f : static_cast<jfloat>(100.0 * (gain / movement));
    }
}

void computeIndicators(const jfloat* highs, const jfloat* lows, const jfloat* closes,
                       const jlong* volumes, jsize size, jfloat* output) {
    // 与 Kotlin 切分顺序一致。MA20 和 BOLL 中轨使用同一窗口均值。
    std::fill_n(output + size, size * (kSeriesCount - 1), std::numeric_limits<jfloat>::quiet_NaN());
    computeVwap(highs, lows, closes, volumes, size, output);
    computeSma(closes, size, 5, output + size);
    computeSma(closes, size, 10, output + 2 * size);
    computeBoll(closes, size, output + 4 * size, output + 5 * size, output + 6 * size);
    std::copy_n(output + 4 * size, size, output + 3 * size);
    computeMacd(closes, size, output + 7 * size, output + 8 * size, output + 9 * size);
    computeRsi(closes, size, 6, output + 10 * size);
    computeRsi(closes, size, 12, output + 11 * size);
    computeRsi(closes, size, 24, output + 12 * size);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_nativeclients_harbor_core_chartnative_NativeChartBridge_computeNative(
    JNIEnv* env, jobject, jfloatArray highs, jfloatArray lows, jfloatArray closes,
    jlongArray volumes, jfloatArray output) {
    if (highs == nullptr || lows == nullptr || closes == nullptr || volumes == nullptr || output == nullptr) {
        throwInvalidBuffers(env);
        return -1;
    }
    const jsize size = env->GetArrayLength(closes);
    if (size <= 0 || size > kMaxCandles || env->GetArrayLength(highs) != size ||
        env->GetArrayLength(lows) != size || env->GetArrayLength(volumes) != size ||
        env->GetArrayLength(output) != size * kSeriesCount) {
        throwInvalidBuffers(env);
        return -1;
    }

    const FloatElements highElements(env, highs, JNI_ABORT);
    if (highElements.get() == nullptr || env->ExceptionCheck()) return -1;
    const FloatElements lowElements(env, lows, JNI_ABORT);
    if (lowElements.get() == nullptr || env->ExceptionCheck()) return -1;
    const FloatElements closeElements(env, closes, JNI_ABORT);
    if (closeElements.get() == nullptr || env->ExceptionCheck()) return -1;
    const LongElements volumeElements(env, volumes, JNI_ABORT);
    if (volumeElements.get() == nullptr || env->ExceptionCheck()) return -1;
    const FloatElements outputElements(env, output, 0);
    if (outputElements.get() == nullptr || env->ExceptionCheck()) return -1;

    using Clock = std::chrono::steady_clock;
    const auto start = Clock::now();
    computeIndicators(highElements.get(), lowElements.get(), closeElements.get(),
                      volumeElements.get(), size, outputElements.get());
    return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now() - start).count();
}
