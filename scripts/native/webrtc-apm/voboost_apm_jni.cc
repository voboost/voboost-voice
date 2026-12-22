// JNI-обёртка WebRTC Audio Processing (webrtc-audio-processing 2.1) для ru.voboost.voice.audio.WebRtcApm.
//
// Вход: блок 6-канального потока libSpeechRecord4Mic (16 бит interleaved, ch4/ch5 — сигнал динамиков)
// и моно-сигнал микрофонов того же блока. Выход: обработанное моно (AEC -> NS -> усиление с ограничителем)
// записывается на место входного моно. APM работает кадрами по 10 мс, поэтому внутри очереди:
// выход отстаёт от входа ровно на один кадр, длина выхода всегда равна длине входа.

#include <jni.h>
#include <android/log.h>

#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

#include "api/audio/audio_processing.h"
#include "api/scoped_refptr.h"

#define LOG_TAG "WebRtcApm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kSourceChannels = 6;
constexpr int kRefChannel = 4;  // ch4, ch5 — опорные каналы
constexpr int kRefChannels = 2;

struct Apm {
  rtc::scoped_refptr<webrtc::AudioProcessing> apm;
  webrtc::StreamConfig captureConfig;
  webrtc::StreamConfig renderConfig;
  int frameSamples = 0;  // сэмплов на канал в кадре 10 мс

  std::vector<int16_t> captureIn;   // накопление моно до кадра
  std::vector<int16_t> renderIn;    // накопление опорных каналов (interleaved) до кадра
  std::vector<int16_t> renderOut;   // выход ProcessReverseStream (не используется)
  std::vector<int16_t> captureOut;  // выход ProcessStream за кадр
  std::vector<int16_t> outFifo;     // обработанное моно, ожидающее выдачи
  size_t captureFill = 0;
  size_t outRead = 0;
  int lastError = 0;
};

int16_t readSample(const jbyte* data, size_t index) {
  const auto* bytes = reinterpret_cast<const uint8_t*>(data) + index * 2;
  return static_cast<int16_t>(bytes[0] | (bytes[1] << 8));
}

void writeSample(jbyte* data, size_t index, int16_t value) {
  auto* bytes = reinterpret_cast<uint8_t*>(data) + index * 2;
  bytes[0] = static_cast<uint8_t>(value & 0xFF);
  bytes[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
}

void processFrame(Apm* s) {
  if (s->renderConfig.num_channels() > 0) {
    int err = s->apm->ProcessReverseStream(s->renderIn.data(), s->renderConfig, s->renderConfig,
                                           s->renderOut.data());
    if (err != 0 && err != s->lastError) LOGW("ProcessReverseStream error %d", err);
    s->lastError = err;
    // Опорный сигнал снят в том же потоке, что и микрофоны: задержку оценивает сам AEC3
    s->apm->set_stream_delay_ms(0);
  }
  int err = s->apm->ProcessStream(s->captureIn.data(), s->captureConfig, s->captureConfig,
                                  s->captureOut.data());
  if (err != 0 && err != s->lastError) LOGW("ProcessStream error %d", err);
  s->lastError = err;
  s->outFifo.insert(s->outFifo.end(), s->captureOut.begin(), s->captureOut.end());
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_ru_voboost_voice_audio_WebRtcApm_nativeCreate(JNIEnv*, jclass, jint sampleRate, jboolean echoCancel,
                                                   jint noiseLevel, jboolean highPass, jfloat gainDb) {
  webrtc::AudioProcessing::Config config;
  config.echo_canceller.enabled = echoCancel;
  config.echo_canceller.mobile_mode = false;
  config.high_pass_filter.enabled = highPass;
  config.noise_suppression.enabled = noiseLevel >= 0;
  if (noiseLevel >= 0) {
    config.noise_suppression.level =
        static_cast<webrtc::AudioProcessing::Config::NoiseSuppression::Level>(noiseLevel > 3 ? 3 : noiseLevel);
  }
  // Сырой HOTWORD-поток тихий: фиксированное усиление после обработки, с ограничителем вместо обрезки
  config.gain_controller2.enabled = gainDb > 0;
  config.gain_controller2.fixed_digital.gain_db = gainDb;

  auto apm = webrtc::AudioProcessingBuilder().SetConfig(config).Create();
  if (!apm) return 0;

  auto* s = new Apm();
  s->apm = apm;
  s->frameSamples = sampleRate / 100;
  s->captureConfig = webrtc::StreamConfig(sampleRate, 1);
  s->renderConfig = webrtc::StreamConfig(sampleRate, echoCancel ? kRefChannels : 0);
  s->captureIn.resize(s->frameSamples);
  s->renderIn.resize(s->frameSamples * kRefChannels);
  s->renderOut.resize(s->frameSamples * kRefChannels);
  s->captureOut.resize(s->frameSamples);
  s->outFifo.assign(s->frameSamples, 0);  // задержка в один кадр
  LOGI("Created: rate=%d aec=%d ns=%d hpf=%d gain=%.1f dB", sampleRate, echoCancel, noiseLevel, highPass, gainDb);
  return reinterpret_cast<jlong>(s);
}

JNIEXPORT jint JNICALL
Java_ru_voboost_voice_audio_WebRtcApm_nativeProcess(JNIEnv* env, jclass, jlong handle, jbyteArray source,
                                                    jint frames, jbyteArray mono) {
  auto* s = reinterpret_cast<Apm*>(handle);
  if (!s || frames <= 0) return 0;

  jbyte* src = env->GetByteArrayElements(source, nullptr);
  jbyte* dst = env->GetByteArrayElements(mono, nullptr);
  const bool withRender = s->renderConfig.num_channels() > 0;

  for (int i = 0; i < frames; i++) {
    s->captureIn[s->captureFill] = readSample(dst, i);
    if (withRender) {
      for (int r = 0; r < kRefChannels; r++) {
        s->renderIn[s->captureFill * kRefChannels + r] =
            readSample(src, static_cast<size_t>(i) * kSourceChannels + kRefChannel + r);
      }
    }
    if (++s->captureFill == static_cast<size_t>(s->frameSamples)) {
      processFrame(s);
      s->captureFill = 0;
    }
  }

  // Выдаём столько же сэмплов, сколько пришло (в очереди всегда есть запас в один кадр)
  for (int i = 0; i < frames; i++) writeSample(dst, i, s->outFifo[s->outRead++]);
  if (s->outRead >= static_cast<size_t>(s->frameSamples)) {
    s->outFifo.erase(s->outFifo.begin(), s->outFifo.begin() + s->outRead);
    s->outRead = 0;
  }

  env->ReleaseByteArrayElements(source, src, JNI_ABORT);
  env->ReleaseByteArrayElements(mono, dst, 0);
  return frames;
}

// [ERL dB, ERLE dB, задержка эха мс, вероятность остаточного эха]; NaN — нет данных
JNIEXPORT jfloatArray JNICALL
Java_ru_voboost_voice_audio_WebRtcApm_nativeStats(JNIEnv* env, jclass, jlong handle) {
  auto* s = reinterpret_cast<Apm*>(handle);
  jfloatArray result = env->NewFloatArray(4);
  if (!s) return result;
  auto stats = s->apm->GetStatistics();
  const float nan = __builtin_nanf("");
  jfloat values[4] = {
      stats.echo_return_loss ? static_cast<float>(*stats.echo_return_loss) : nan,
      stats.echo_return_loss_enhancement ? static_cast<float>(*stats.echo_return_loss_enhancement) : nan,
      stats.delay_ms ? static_cast<float>(*stats.delay_ms) : nan,
      stats.residual_echo_likelihood ? static_cast<float>(*stats.residual_echo_likelihood) : nan,
  };
  env->SetFloatArrayRegion(result, 0, 4, values);
  return result;
}

JNIEXPORT void JNICALL
Java_ru_voboost_voice_audio_WebRtcApm_nativeRelease(JNIEnv*, jclass, jlong handle) {
  delete reinterpret_cast<Apm*>(handle);
}

}  // extern "C"
