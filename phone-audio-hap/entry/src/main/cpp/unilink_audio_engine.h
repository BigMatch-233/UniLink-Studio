/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

#ifndef UNILINK_AUDIO_ENGINE_H
#define UNILINK_AUDIO_ENGINE_H

#include <atomic>
#include <cstdint>
#include <functional>
#include <mutex>
#include <thread>

#include <multimedia/player_framework/native_avscreen_capture.h>

namespace unilink {

/**
 * UniLink Audio Protocol v1 (ULKA) — Clean-room binary framing specification:
 *   1. Handshake (20 bytes, Big-Endian):
 *      [0..3]   ASCII Magic "ULKA" (0x554C4B41)
 *      [4..5]   Protocol Version (uint16_be = 1)
 *      [6..7]   Flags (uint16_be = 0, raw PCM S16LE)
 *      [8..11]  Sample Rate Hz (uint32_be, e.g. 48000)
 *      [12..15] Channels (uint32_be, e.g. 2)
 *      [16..19] Bit Depth (uint32_be, e.g. 16)
 *   2. Desktop Ack (4 bytes):
 *      ASCII 'O', 'K', 0x00, 0x01
 *   3. Media Packets:
 *      [0]      Packet Type (0x01 = PCM audio frame, 0x02 = Heartbeat)
 *      [1..4]   Payload Length (uint32_be)
 *      [5..N]   Payload Bytes
 */
struct ProtocolSpec {
    static constexpr uint16_t kDefaultPort = 19960;
    static constexpr uint32_t kMagic = 0x554C4B41u; // "ULKA"
    static constexpr uint16_t kVersion = 1;
    static constexpr uint16_t kFlagsPcmS16LE = 0;
    static constexpr size_t kHandshakeBytes = 20;
    static constexpr size_t kAckBytes = 4;
    static constexpr uint8_t kPacketPcm = 0x01;
    static constexpr uint8_t kPacketHeartbeat = 0x02;
    static constexpr int32_t kDefaultSampleRate = 48000;
    static constexpr int32_t kDefaultChannels = 2;
    static constexpr int32_t kDefaultBitDepth = 16;
};

class AudioStreamEngine {
public:
    using StateCallback = std::function<void()>;

    AudioStreamEngine() = default;
    ~AudioStreamEngine();

    AudioStreamEngine(const AudioStreamEngine &) = delete;
    AudioStreamEngine &operator=(const AudioStreamEngine &) = delete;

    void SetConsentCallback(StateCallback cb);
    void SetClosedCallback(StateCallback cb);

    bool Start(uint16_t port = ProtocolSpec::kDefaultPort);
    void Stop();
    bool IsRunning() const { return active_.load(std::memory_order_acquire); }

private:
    void TransportLoop(uint16_t port);
    void CloseSocketLocked();
    bool SendAll(int fd, const uint8_t *data, size_t len);
    bool WriteHandshake(int fd, int32_t sampleRate, int32_t channels, int32_t bitDepth);
    bool ReadDesktopAck(int fd);
    bool SendPacket(int fd, uint8_t packetType, const uint8_t *payload, uint32_t length);

    void HandleCaptureState(OH_AVScreenCaptureStateCode stateCode);
    void HandleAudioBuffer(OH_AVBuffer *buffer, OH_AVScreenCaptureBufferType bufferType);
    void HandleCaptureError(int32_t errorCode);

    static void OnStateBridge(struct OH_AVScreenCapture *capture,
                              OH_AVScreenCaptureStateCode stateCode,
                              void *userData);
    static void OnBufferBridge(struct OH_AVScreenCapture *capture,
                               OH_AVBuffer *buffer,
                               OH_AVScreenCaptureBufferType bufferType,
                               int64_t timestamp,
                               void *userData);
    static void OnErrorBridge(struct OH_AVScreenCapture *capture,
                              int32_t errorCode,
                              void *userData);

    static void WriteU16BE(uint8_t *dst, uint16_t value);
    static void WriteU32BE(uint8_t *dst, uint32_t value);

    std::atomic<bool> active_{false};
    std::atomic<bool> handshakeDone_{false};
    std::atomic<int32_t> sampleRate_{ProtocolSpec::kDefaultSampleRate};
    std::atomic<int32_t> channels_{ProtocolSpec::kDefaultChannels};

    std::mutex ioMutex_;
    int sockFd_{-1};

    std::mutex captureMutex_;
    OH_AVScreenCapture *capture_{nullptr};

    std::mutex cbMutex_;
    StateCallback onConsent_;
    StateCallback onClosed_;

    std::thread transportThread_;
};

} // namespace unilink

#endif // UNILINK_AUDIO_ENGINE_H
