package com.hnscrcpy.files;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * UniLink 鸿蒙伴侣（{@code phone-audio-hap}）无线文件互传二进制帧协议（走 {@code hdc rport tcp:9961}）。
 *
 * <p>统一帧头格式（Big-Endian）：
 * {@code [u8 type][u32 nameLen][utf8 nameBytes][u64 payloadLen][payloadBytes]}
 */
public final class HarmonyFileProtocol {

    public static final int PHONE_FILE_PORT = 9961;

    public static final int MSG_HELLO = 0x01;
    public static final int MSG_FILE_TO_MAC = 0x02;
    public static final int MSG_FILE_TO_PHONE = 0x03;
    public static final int MSG_ACK = 0x04;
    public static final int MSG_LIST_REQ = 0x05;
    public static final int MSG_LIST_RESP = 0x06;
    public static final int MSG_DELETE_REQ = 0x07;
    public static final int MSG_PULL_REQ = 0x08;
    public static final int MSG_PING = 0x09;
    public static final int MSG_PONG = 0x0A;

    private static final int MAX_NAME_BYTES = 16 * 1024;
    private static final int STREAM_BUF_SIZE = 64 * 1024;

    public record FrameHeader(int type, String name, long payloadLen) { }

    private HarmonyFileProtocol() {
    }

    public static void writeHeader(DataOutputStream dos, int type, String name, long payloadLen)
            throws IOException {
        byte[] nameBytes = (name == null ? "" : name).getBytes(StandardCharsets.UTF_8);
        dos.writeByte(type & 0xFF);
        dos.writeInt(nameBytes.length);
        if (nameBytes.length > 0) {
            dos.write(nameBytes);
        }
        dos.writeLong(Math.max(0L, payloadLen));
    }

    public static void writeControlFrame(DataOutputStream dos, int type, String name, byte[] payload)
            throws IOException {
        int len = payload == null ? 0 : payload.length;
        writeHeader(dos, type, name, len);
        if (len > 0) {
            dos.write(payload);
        }
        dos.flush();
    }

    public static void writeStreamFrame(DataOutputStream dos, int type, String name,
                                        InputStream content, long length) throws IOException {
        writeHeader(dos, type, name, length);
        byte[] buf = new byte[STREAM_BUF_SIZE];
        long remaining = length;
        while (remaining > 0) {
            int toRead = (int) Math.min(buf.length, remaining);
            int n = content.read(buf, 0, toRead);
            if (n < 0) {
                throw new IOException("unexpected EOF while streaming file: " + name);
            }
            dos.write(buf, 0, n);
            remaining -= n;
        }
        dos.flush();
    }

    public static FrameHeader readHeader(DataInputStream dis) throws IOException {
        int type;
        try {
            type = dis.readUnsignedByte();
        } catch (java.io.EOFException eof) {
            return null;
        }
        int nameLen = dis.readInt();
        if (nameLen < 0 || nameLen > MAX_NAME_BYTES) {
            throw new IOException("invalid HarmonyFileProtocol name length: " + nameLen);
        }
        byte[] nameBytes = new byte[nameLen];
        if (nameLen > 0) {
            dis.readFully(nameBytes);
        }
        long payloadLen = dis.readLong();
        if (payloadLen < 0) {
            throw new IOException("invalid HarmonyFileProtocol payload length: " + payloadLen);
        }
        return new FrameHeader(type, new String(nameBytes, StandardCharsets.UTF_8), payloadLen);
    }

    public static void copyExact(DataInputStream dis, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[STREAM_BUF_SIZE];
        long remaining = length;
        while (remaining > 0) {
            int toRead = (int) Math.min(buf.length, remaining);
            int n = dis.read(buf, 0, toRead);
            if (n < 0) {
                throw new IOException("unexpected EOF reading frame payload");
            }
            out.write(buf, 0, n);
            remaining -= n;
        }
    }

    public static byte[] readPayloadBytes(DataInputStream dis, long length) throws IOException {
        if (length > 16 * 1024 * 1024) {
            throw new IOException("control payload too large: " + length);
        }
        byte[] data = new byte[(int) length];
        if (data.length > 0) {
            dis.readFully(data);
        }
        return data;
    }
}
