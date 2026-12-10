/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

#include "napi/native_api.h"
#include "unilink_audio_engine.h"

#include <mutex>

namespace {

unilink::AudioStreamEngine &SharedEngine() {
    static unilink::AudioStreamEngine instance;
    return instance;
}

std::mutex g_tsfnMutex;
napi_threadsafe_function g_consentTsfn = nullptr;
napi_threadsafe_function g_closedTsfn = nullptr;

void InvokeZeroArgJsCallback(napi_env env, napi_value jsCb, void * /*ctx*/, void * /*data*/) {
    if (env == nullptr || jsCb == nullptr) {
        return;
    }
    napi_value undefinedVal = nullptr;
    napi_get_undefined(env, &undefinedVal);
    napi_call_function(env, undefinedVal, jsCb, 0, nullptr, nullptr);
}

napi_value RegisterZeroArgCallback(napi_env env,
                                   napi_callback_info info,
                                   const char *resourceTag,
                                   napi_threadsafe_function *slot,
                                   bool isConsent) {
    size_t argc = 1;
    napi_value args[1]{};
    napi_get_cb_info(env, info, &argc, args, nullptr, nullptr);
    if (argc < 1) {
        return nullptr;
    }
    napi_valuetype type = napi_undefined;
    napi_typeof(env, args[0], &type);
    if (type != napi_function) {
        return nullptr;
    }

    napi_value resourceName = nullptr;
    napi_create_string_utf8(env, resourceTag, NAPI_AUTO_LENGTH, &resourceName);

    napi_threadsafe_function nextTsfn = nullptr;
    if (napi_create_threadsafe_function(env,
                                        args[0],
                                        nullptr,
                                        resourceName,
                                        0,
                                        1,
                                        nullptr,
                                        nullptr,
                                        nullptr,
                                        InvokeZeroArgJsCallback,
                                        &nextTsfn) != napi_ok) {
        return nullptr;
    }

    napi_threadsafe_function oldTsfn = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_tsfnMutex);
        oldTsfn = *slot;
        *slot = nextTsfn;
    }
    if (oldTsfn != nullptr) {
        napi_release_threadsafe_function(oldTsfn, napi_tsfn_abort);
    }

    auto trigger = [slot]() {
        std::lock_guard<std::mutex> lock(g_tsfnMutex);
        if (*slot != nullptr) {
            napi_call_threadsafe_function(*slot, nullptr, napi_tsfn_nonblocking);
        }
    };
    if (isConsent) {
        SharedEngine().SetConsentCallback(trigger);
    } else {
        SharedEngine().SetClosedCallback(trigger);
    }
    return nullptr;
}

napi_value NapiStartStream(napi_env env, napi_callback_info info) {
    size_t argc = 1;
    napi_value args[1]{};
    napi_get_cb_info(env, info, &argc, args, nullptr, nullptr);

    uint16_t port = unilink::ProtocolSpec::kDefaultPort;
    if (argc >= 1) {
        int32_t rawPort = 0;
        if (napi_get_value_int32(env, args[0], &rawPort) == napi_ok && rawPort > 0 && rawPort <= 65535) {
            port = static_cast<uint16_t>(rawPort);
        }
    }

    bool ok = SharedEngine().Start(port);
    napi_value result = nullptr;
    napi_get_boolean(env, ok, &result);
    return result;
}

napi_value NapiStopStream(napi_env env, napi_callback_info /*info*/) {
    SharedEngine().Stop();
    napi_value undef = nullptr;
    napi_get_undefined(env, &undef);
    return undef;
}

napi_value NapiIsStreaming(napi_env env, napi_callback_info /*info*/) {
    napi_value result = nullptr;
    napi_get_boolean(env, SharedEngine().IsRunning(), &result);
    return result;
}

napi_value NapiOnCaptureConsent(napi_env env, napi_callback_info info) {
    return RegisterZeroArgCallback(env, info, "unilink_consent", &g_consentTsfn, true);
}

napi_value NapiOnStreamClosed(napi_env env, napi_callback_info info) {
    return RegisterZeroArgCallback(env, info, "unilink_closed", &g_closedTsfn, false);
}

napi_value InitModule(napi_env env, napi_value exports) {
    napi_property_descriptor props[] = {
        {"startStream", nullptr, NapiStartStream, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"stopStream", nullptr, NapiStopStream, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"isStreaming", nullptr, NapiIsStreaming, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"onCaptureConsent", nullptr, NapiOnCaptureConsent, nullptr, nullptr, nullptr, napi_default, nullptr},
        {"onStreamClosed", nullptr, NapiOnStreamClosed, nullptr, nullptr, nullptr, napi_default, nullptr},
    };
    napi_define_properties(env, exports, sizeof(props) / sizeof(props[0]), props);
    return exports;
}

napi_module g_unilinkAudioModule = {
    .nm_version = 1,
    .nm_flags = 0,
    .nm_filename = nullptr,
    .nm_register_func = InitModule,
    .nm_modname = "entry",
    .nm_priv = nullptr,
    .reserved = {nullptr},
};

} // namespace

extern "C" __attribute__((constructor)) void RegisterUniLinkAudioModule(void) {
    napi_module_register(&g_unilinkAudioModule);
}
