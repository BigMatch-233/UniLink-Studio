/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

#include "unilink_audio_engine.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>

#include <chrono>
#include <cstring>

#include <multimedia/player_framework/native_avbuffer.h>
#include <multimedia/player_framework/native_avcodec_base.h>
#include <multimedia/player_framework/native_avformat.h>
#include <multimedia/player_framework/native_avscreen_capture_base.h>
#include <multimedia/player_framework/native_avscreen_capture_errors.h>

namespace unilink {

AudioStreamEngine::~AudioStreamEngine() {
    Stop();
}

void AudioStreamEngine::SetConsentCallback(StateCallback cb) {
    std::lock_guard<std::mutex> lock(cbMutex_);
    onConsent_ = std::move(cb);
}

void AudioStreamEngine::SetClosedCallback(StateCallback cb) {
    std::lock_guard<std::mutex> lock(cbMutex_);
    onClosed_ = std::move(cb);
}

void AudioStreamEngine::WriteU16BE(uint8_t *dst, uint16_t value) {
    dst[0] = static_cast<uint8_t>((value >> 8) & 0xFFu);
    dst[1] = static_cast<uint8_t>(value & 0xFFu);
}

void AudioStreamEngine::WriteU32BE(uint8_t *dst, uint32_t value) {
    dst[0] = static_cast<uint8_t>((value >> 24) & 0xFFu);
    dst[1] = static_cast<uint8_t>((value >> 16) & 0xFFu);
    dst[2] = static_cast<uint8_t>((value >> 8) & 0xFFu);
    dst[3] = static_cast<uint8_t>(value & 0xFFu);
}

bool AudioStreamEngine::Start(uint16_t port) {
    if (active_.exchange(true, std::memory_order_acq_rel)) {
        return true;
    }
    handshakeDone_.store(false, std::memory_order_release);
    sampleRate_.store(ProtocolSpec::kDefaultSampleRate, std::memory_order_release);
    channels_.store(ProtocolSpec::kDefaultChannels, std::memory_order_release);

    OH_AVScreenCapture *cap = OH_AVScreenCapture_Create();
    if (cap == nullptr) {
        active_.store(false, std::memory_order_release);
        return false;
    }

    OH_AVScreenCaptureConfig cfg{};
    cfg.captureMode = OH_CAPTURE_HOME_SCREEN;
    cfg.dataType = OH_ORIGINAL_STREAM;
    cfg.audioInfo.innerCapInfo.audioSampleRate = ProtocolSpec::kDefaultSampleRate;
    cfg.audioInfo.innerCapInfo.audioChannels = ProtocolSpec::kDefaultChannels;
    cfg.audioInfo.innerCapInfo.audioSource = OH_ALL_PLAYBACK;
    // Video width/height stay 0 so only internal playback audio is captured.

    OH_AVScreenCapture_SetMicrophoneEnabled(cap, false);
    OH_AVScreenCapture_SetStateCallback(cap, &AudioStreamEngine::OnStateBridge, this);
    OH_AVScreenCapture_SetDataCallback(cap, &AudioStreamEngine::OnBufferBridge, this);
    OH_AVScreenCapture_SetErrorCallback(cap, &AudioStreamEngine::OnErrorBridge, this);

    if (OH_AVScreenCapture_Init(cap, cfg) != AV_SCREEN_CAPTURE_ERR_OK) {
        OH_AVScreenCapture_Release(cap);
        active_.store(false, std::memory_order_release);
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(captureMutex_);
        capture_ = cap;
    }

    transportThread_ = std::thread(&AudioStreamEngine::TransportLoop, this, port);

    if (OH_AVScreenCapture_StartScreenCapture(cap) != AV_SCREEN_CAPTURE_ERR_OK) {
        Stop();
        return false;
    }
    return true;
}

void AudioStreamEngine::Stop() {
    bool wasActive = active_.exchange(false, std::memory_order_acq_rel);
    handshakeDone_.store(false, std::memory_order_release);

    {
        std::lock_guard<std::mutex> lock(ioMutex_);
        CloseSocketLocked();
    }

    OH_AVScreenCapture *cap = nullptr;
    {
        std::lock_guard<std::mutex> lock(captureMutex_);
        cap = capture_;
        capture_ = nullptr;
    }
    if (cap != nullptr) {
        OH_AVScreenCapture_StopScreenCapture(cap);
        OH_AVScreenCapture_Release(cap);
    }

    if (transportThread_.joinable()) {
        if (transportThread_.get_id() == std::this_thread::get_id()) {
            transportThread_.detach();
        } else {
            transportThread_.join();
        }
    }

    if (wasActive) {
        StateCallback closedCb;
        {
            std::lock_guard<std::mutex> lock(cbMutex_);
            closedCb = onClosed_;
        }
        if (closedCb) {
            closedCb();
        }
    }
}

void AudioStreamEngine::CloseSocketLocked() {
    if (sockFd_ >= 0) {
        shutdown(sockFd_, SHUT_RDWR);
        close(sockFd_);
        sockFd_ = -1;
    }
}

bool AudioStreamEngine::SendAll(int fd, const uint8_t *data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = send(fd, data + sent, len - sent, MSG_NOSIGNAL);
        if (n <= 0) {
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool AudioStreamEngine::WriteHandshake(int fd, int32_t sampleRate, int32_t channels, int32_t bitDepth) {
    uint8_t header[ProtocolSpec::kHandshakeBytes]{};
    WriteU32BE(header, ProtocolSpec::kMagic);
    WriteU16BE(header + 4, ProtocolSpec::kVersion);
    WriteU16BE(header + 6, ProtocolSpec::kFlagsPcmS16LE);
    WriteU32BE(header + 8, static_cast<uint32_t>(sampleRate));
    WriteU32BE(header + 12, static_cast<uint32_t>(channels));
    WriteU32BE(header + 16, static_cast<uint32_t>(bitDepth));
    return SendAll(fd, header, sizeof(header));
}

bool AudioStreamEngine::ReadDesktopAck(int fd) {
    uint8_t ack[ProtocolSpec::kAckBytes]{};
    size_t got = 0;
    while (got < sizeof(ack)) {
        ssize_t n = recv(fd, ack + got, sizeof(ack) - got, 0);
        if (n <= 0) {
            return false;
        }
        got += static_cast<size_t>(n);
    }
    return ack[0] == 'O' && ack[1] == 'K' && ack[2] == 0x00 && ack[3] == 0x01;
}

bool AudioStreamEngine::SendPacket(int fd, uint8_t packetType, const uint8_t *payload, uint32_t length) {
    uint8_t prefix[5];
    prefix[0] = packetType;
    WriteU32BE(prefix + 1, length);
    if (!SendAll(fd, prefix, sizeof(prefix))) {
        return false;
    }
    if (length > 0 && payload != nullptr) {
        return SendAll(fd, payload, length);
    }
    return true;
}

void AudioStreamEngine::TransportLoop(uint16_t port) {
    // Connect out to localhost:<port> which is reverse-forwarded via `hdc rport` to UniLink Desktop.
    while (active_.load(std::memory_order_acquire)) {
        int fd = socket(AF_INET, SOCK_STREAM, 0);
        if (fd < 0) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
            continue;
        }

        int one = 1;
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));

        struct timeval tv{};
        tv.tv_sec = 4;
        tv.tv_usec = 0;
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        addr.sin_port = htons(port);

        if (connect(fd, reinterpret_cast<sockaddr *>(&addr), sizeof(addr)) != 0) {
            close(fd);
            std::this_thread::sleep_for(std::chrono::milliseconds(450));
            continue;
        }

        const int32_t sr = sampleRate_.load(std::memory_order_acquire);
        const int32_t ch = channels_.load(std::memory_order_acquire);
        if (!WriteHandshake(fd, sr, ch, ProtocolSpec::kDefaultBitDepth) || !ReadDesktopAck(fd)) {
            close(fd);
            std::this_thread::sleep_for(std::chrono::milliseconds(450));
            continue;
        }

        // Remove short read timeout once handshake succeeds so blocking peer-disconnect monitor waits cleanly.
        tv.tv_sec = 2;
        tv.tv_usec = 0;
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

        {
            std::lock_guard<std::mutex> lock(ioMutex_);
            CloseSocketLocked();
            sockFd_ = fd;
        }
        handshakeDone_.store(true, std::memory_order_release);

        // Wait until peer closes socket or engine stops, sending periodic heartbeats if idle.
        uint8_t probe = 0;
        while (active_.load(std::memory_order_acquire)) {
            ssize_t r = recv(fd, &probe, 1, 0);
            if (r == 0) {
                break; // Peer closed cleanly
            }
            if (r < 0) {
                if (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) {
                    std::lock_guard<std::mutex> lock(ioMutex_);
                    if (sockFd_ == fd) {
                        if (!SendPacket(fd, ProtocolSpec::kPacketHeartbeat, nullptr, 0)) {
                            break;
                        }
                    } else {
                        break;
                    }
                    continue;
                }
                break;
            }
        }

        handshakeDone_.store(false, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(ioMutex_);
            if (sockFd_ == fd) {
                CloseSocketLocked();
            } else {
                close(fd);
            }
        }
        if (active_.load(std::memory_order_acquire)) {
            std::this_thread::sleep_for(std::chrono::milliseconds(450));
        }
    }
}

void AudioStreamEngine::HandleCaptureState(OH_AVScreenCaptureStateCode stateCode) {
    if (stateCode == OH_SCREEN_CAPTURE_STATE_STARTED) {
        StateCallback cb;
        {
            std::lock_guard<std::mutex> lock(cbMutex_);
            cb = onConsent_;
        }
        if (cb) {
            cb();
        }
        return;
    }
    if (stateCode == OH_SCREEN_CAPTURE_STATE_CANCELED ||
        stateCode == OH_SCREEN_CAPTURE_STATE_STOPPED_BY_USER ||
        stateCode == OH_SCREEN_CAPTURE_STATE_INTERRUPTED_BY_OTHER ||
        stateCode == OH_SCREEN_CAPTURE_STATE_STOPPED_BY_CALL) {
        active_.store(false, std::memory_order_release);
        handshakeDone_.store(false, std::memory_order_release);
        std::lock_guard<std::mutex> lock(ioMutex_);
        CloseSocketLocked();
    }
}

void AudioStreamEngine::HandleAudioBuffer(OH_AVBuffer *buffer, OH_AVScreenCaptureBufferType bufferType) {
    if (buffer == nullptr || bufferType != OH_SCREEN_CAPTURE_BUFFERTYPE_AUDIO_INNER) {
        return;
    }
    if (!active_.load(std::memory_order_acquire) || !handshakeDone_.load(std::memory_order_acquire)) {
        return;
    }

    OH_AVCodecBufferAttr attr{};
    if (OH_AVBuffer_GetBufferAttr(buffer, &attr) != AV_ERR_OK || attr.size <= 0) {
        return;
    }
    uint8_t *baseAddr = OH_AVBuffer_GetAddr(buffer);
    if (baseAddr == nullptr) {
        return;
    }
    const uint8_t *pcmPtr = baseAddr + attr.offset;
    const uint32_t pcmLen = static_cast<uint32_t>(attr.size);

    std::lock_guard<std::mutex> lock(ioMutex_);
    if (sockFd_ < 0) {
        return;
    }
    if (!SendPacket(sockFd_, ProtocolSpec::kPacketPcm, pcmPtr, pcmLen)) {
        handshakeDone_.store(false, std::memory_order_release);
        CloseSocketLocked();
    }
}

void AudioStreamEngine::HandleCaptureError(int32_t /*errorCode*/) {
    active_.store(false, std::memory_order_release);
    handshakeDone_.store(false, std::memory_order_release);
    std::lock_guard<std::mutex> lock(ioMutex_);
    CloseSocketLocked();
}

void AudioStreamEngine::OnStateBridge(struct OH_AVScreenCapture * /*capture*/,
                                      OH_AVScreenCaptureStateCode stateCode,
                                      void *userData) {
    auto *self = static_cast<AudioStreamEngine *>(userData);
    if (self != nullptr) {
        self->HandleCaptureState(stateCode);
    }
}

void AudioStreamEngine::OnBufferBridge(struct OH_AVScreenCapture * /*capture*/,
                                       OH_AVBuffer *buffer,
                                       OH_AVScreenCaptureBufferType bufferType,
                                       int64_t /*timestamp*/,
                                       void *userData) {
    auto *self = static_cast<AudioStreamEngine *>(userData);
    if (self != nullptr) {
        self->HandleAudioBuffer(buffer, bufferType);
    }
}

void AudioStreamEngine::OnErrorBridge(struct OH_AVScreenCapture * /*capture*/,
                                      int32_t errorCode,
                                      void *userData) {
    auto *self = static_cast<AudioStreamEngine *>(userData);
    if (self != nullptr) {
        self->HandleCaptureError(errorCode);
    }
}

} // namespace unilink
