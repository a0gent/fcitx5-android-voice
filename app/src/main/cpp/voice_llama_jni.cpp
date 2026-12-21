/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
#include <jni.h>
#include <llama.h>

#include <algorithm>
#include <chrono>
#include <memory>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace {
constexpr int contextSize = 2048;
constexpr int maxOutputTokens = 512;
constexpr auto streamThrottleInterval = std::chrono::milliseconds(50);

void throwIllegalState(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) return;
    auto type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
}

std::string fromBytes(JNIEnv* env, jbyteArray bytes) {
    std::string result(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, result.size(), reinterpret_cast<jbyte*>(result.data()));
    return result;
}

void tokenize(const llama_vocab* vocab, const std::string& text, bool bos, bool special,
              std::vector<llama_token>& tokens) {
    int count = llama_tokenize(vocab, text.data(), text.size(), nullptr, 0, bos, special);
    if (count == 0) return;
    if (count > 0 || count < -contextSize) throw std::runtime_error("Invalid translation prompt length");
    const auto start = tokens.size();
    tokens.resize(start - count);
    if (llama_tokenize(vocab, text.data(), text.size(), tokens.data() + start, -count, bos, special)
        != -count) throw std::runtime_error("Could not tokenize the translation prompt");
}

void decode(llama_context* context, llama_batch_ext* batch, const llama_token* tokens, int count, llama_pos position) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        const auto index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos tokenPosition = position + i;
        if (index < 0 || !llama_batch_ext_set_pos(batch, index, &tokenPosition)) {
            throw std::runtime_error("Could not prepare the translation batch");
        }
    }
    llama_batch_ext_set_output_logits(batch, count - 1, true);
    if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        throw std::runtime_error("Translation inference failed");
    }
}

void appendPiece(const llama_vocab* vocab, llama_token token, std::string& output) {
    std::string piece(128, '\0');
    int count = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
    if (count < 0) {
        piece.resize(-count);
        count = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
    }
    if (count < 0) throw std::runtime_error("Could not decode a translation token");
    output.append(piece.data(), count);
}

size_t utf8ValidEnd(const std::string& text) {
    if (text.empty()) return 0;
    const size_t size = text.size();
    const auto last = static_cast<unsigned char>(text.back());
    if ((last & 0x80) == 0) return size;
    if ((last & 0xC0) == 0xC0) return size - 1;
    const size_t minStart = size > 4 ? size - 4 : 0;
    for (size_t i = size - 1; i > minStart;) {
        --i;
        const auto b = static_cast<unsigned char>(text[i]);
        if ((b & 0xC0) == 0x80) continue;
        size_t expected = 0;
        if ((b & 0xE0) == 0xC0) expected = 2;
        else if ((b & 0xF0) == 0xE0) expected = 3;
        else if ((b & 0xF8) == 0xF0) expected = 4;
        else return size;
        return (size - i < expected) ? i : size;
    }
    return size;
}

void emitChunk(JNIEnv* env, jobject streamCallback, jmethodID onChunk,
               const std::string& output, size_t& emittedBytes, bool force) {
    if (!streamCallback || !onChunk) return;
    const size_t validEnd = force ? output.size() : utf8ValidEnd(output);
    if (validEnd <= emittedBytes) return;
    const size_t count = validEnd - emittedBytes;
    auto chunk = env->NewByteArray(static_cast<jsize>(count));
    if (!chunk) return;
    env->SetByteArrayRegion(chunk, 0, static_cast<jsize>(count),
                            reinterpret_cast<const jbyte*>(output.data() + emittedBytes));
    env->CallVoidMethod(streamCallback, onChunk, chunk);
    env->DeleteLocalRef(chunk);
    emittedBytes = validEnd;
}

std::string translate(llama_model* model, const std::string& prefix, const std::string& transcript,
                      const std::string& suffix, JNIEnv* env, jobject cancellation, jmethodID isActive,
                      jobject streamCallback = nullptr, jmethodID onChunk = nullptr) {
    if (!env->CallBooleanMethod(cancellation, isActive) || env->ExceptionCheck()) return {};
    const auto* vocab = llama_model_get_vocab(model);
    std::vector<llama_token> tokens;
    tokenize(vocab, prefix, true, true, tokens);
    tokenize(vocab, transcript, false, false, tokens);
    tokenize(vocab, suffix, false, true, tokens);
    if (tokens.empty() || tokens.size() + maxOutputTokens > contextSize) {
        throw std::runtime_error("Transcript is too long for the translation model");
    }

    auto params = llama_context_default_params();
    params.n_ctx = contextSize;
    params.n_batch = contextSize;
    params.n_ubatch = 128;
    params.n_threads = std::clamp(std::thread::hardware_concurrency(), 1u, 4u);
    params.n_threads_batch = params.n_threads;
    std::unique_ptr<llama_context, decltype(&llama_free)> context(llama_init_from_model(model, params), llama_free);
    if (!context) throw std::runtime_error("Could not create the translation context");
    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(
        llama_batch_ext_init(context.get()), llama_batch_ext_free);
    if (!batch) throw std::runtime_error("Could not allocate the translation batch");
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_init_greedy(), llama_sampler_free);
    if (!sampler) throw std::runtime_error("Could not create the translation sampler");

    if (!env->CallBooleanMethod(cancellation, isActive) || env->ExceptionCheck()) return {};
    decode(context.get(), batch.get(), tokens.data(), tokens.size(), 0);
    std::string output;
    size_t emittedBytes = 0;
    auto lastEmit = std::chrono::steady_clock::now() - streamThrottleInterval;
    for (int i = 0; i < maxOutputTokens; ++i) {
        if (!env->CallBooleanMethod(cancellation, isActive) || env->ExceptionCheck()) return {};
        auto token = llama_sampler_sample(sampler.get(), context.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) {
            emitChunk(env, streamCallback, onChunk, output, emittedBytes, true);
            if (env->ExceptionCheck()) return {};
            return output;
        }
        appendPiece(vocab, token, output);
        if (streamCallback && onChunk) {
            const auto now = std::chrono::steady_clock::now();
            if (now - lastEmit >= streamThrottleInterval) {
                const size_t before = emittedBytes;
                emitChunk(env, streamCallback, onChunk, output, emittedBytes, false);
                if (env->ExceptionCheck()) return {};
                if (emittedBytes > before) lastEmit = now;
            }
        }
        if (i + 1 < maxOutputTokens) decode(context.get(), batch.get(), &token, 1, tokens.size() + i);
    }
    throw std::runtime_error("Translation exceeded the output token limit");
}
jbyteArray runTranslateJni(JNIEnv* env, jlong handle, jbyteArray prefix, jbyteArray transcript,
                           jbyteArray suffix, jobject cancellation, jobject streamCallback) {
    try {
        auto cancelType = env->GetObjectClass(cancellation);
        if (!cancelType) return nullptr;
        auto isActive = env->GetMethodID(cancelType, "isActive", "()Z");
        env->DeleteLocalRef(cancelType);
        if (!isActive) return nullptr;

        jmethodID onChunk = nullptr;
        if (streamCallback) {
            auto callbackType = env->GetObjectClass(streamCallback);
            if (!callbackType) return nullptr;
            onChunk = env->GetMethodID(callbackType, "onChunk", "([B)V");
            env->DeleteLocalRef(callbackType);
            if (!onChunk) return nullptr;
        }

        const auto prefixText = fromBytes(env, prefix);
        const auto sourceText = fromBytes(env, transcript);
        const auto suffixText = fromBytes(env, suffix);
        if (env->ExceptionCheck()) return nullptr;
        auto output = translate(reinterpret_cast<llama_model*>(handle), prefixText, sourceText, suffixText,
                                env, cancellation, isActive, streamCallback, onChunk);
        if (env->ExceptionCheck()) return nullptr;
        auto result = env->NewByteArray(output.size());
        if (result) {
            env->SetByteArrayRegion(result, 0, output.size(), reinterpret_cast<const jbyte*>(output.data()));
        }
        return result;
    } catch (const std::exception& error) {
        throwIllegalState(env, error.what());
        return nullptr;
    }
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_fcitx_fcitx5_android_input_voice_LocalLlamaEngine_openNative(
        JNIEnv* env, jobject, jbyteArray path) {
    try {
        static const bool initialized = [] {
            llama_backend_init();
            return true;
        }();
        (void) initialized;
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        const auto filename = fromBytes(env, path);
        if (env->ExceptionCheck()) return 0;
        auto* model = llama_model_load_from_file(filename.c_str(), params);
        if (!model) throw std::runtime_error("Could not load the GGUF translation model");
        return reinterpret_cast<jlong>(model);
    } catch (const std::exception& error) {
        throwIllegalState(env, error.what());
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_fcitx_fcitx5_android_input_voice_LocalLlamaEngine_translateNative(
        JNIEnv* env, jobject, jlong handle, jbyteArray prefix, jbyteArray transcript, jbyteArray suffix,
        jobject cancellation) {
    return runTranslateJni(env, handle, prefix, transcript, suffix, cancellation, nullptr);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_fcitx_fcitx5_android_input_voice_LocalLlamaEngine_translateStreamingNative(
        JNIEnv* env, jobject, jlong handle, jbyteArray prefix, jbyteArray transcript, jbyteArray suffix,
        jobject cancellation, jobject streamCallback) {
    return runTranslateJni(env, handle, prefix, transcript, suffix, cancellation, streamCallback);
}

extern "C" JNIEXPORT void JNICALL
Java_org_fcitx_fcitx5_android_input_voice_LocalLlamaEngine_closeNative(
        JNIEnv*, jobject, jlong handle) {
    llama_model_free(reinterpret_cast<llama_model*>(handle));
}
