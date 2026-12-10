import { socket } from '@kit.NetworkKit';
import { fileIo as fs } from '@kit.CoreFileKit';
import { util } from '@kit.ArkTS';
import { deviceInfo, BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const TAG: string = 'UniLinkFileBridge';
const DOMAIN: number = 0x0000;

export const FILE_HUB_PORT: number = 9961;

const MSG_HELLO: number = 0x01;
const MSG_FILE_TO_MAC: number = 0x02;
const MSG_FILE_TO_PHONE: number = 0x03;
const MSG_ACK: number = 0x04;
const MSG_LIST_REQ: number = 0x05;
const MSG_LIST_RESP: number = 0x06;
const MSG_DELETE_REQ: number = 0x07;
const MSG_PULL_REQ: number = 0x08;
const MSG_PING: number = 0x09;
const MSG_PONG: number = 0x0A;

const CHUNK_SIZE: number = 65536;

export interface ReceivedFileItem {
  name: string;
  path: string;
  size: number;
  mtimeMs: number;
}

export interface FileBridgeCallbacks {
  onConnectionChanged: (connected: boolean, statusText: string) => void;
  onInboxChanged: (items: ReceivedFileItem[]) => void;
  onNotice: (message: string) => void;
}

/**
 * 鸿蒙端无线文件互传客户端（与 Mac 端 HarmonyFileHub 经 hdc rport tcp:9961 双向通信）。
 * 支持流式收发大文件（零全量内存拷贝），断线后每 2.5 秒自动静默重连。
 */
export class FileBridge {
  private readonly inboxDir: string;
  private readonly callbacks: FileBridgeCallbacks;
  private readonly encoder: util.TextEncoder = new util.TextEncoder();
  private readonly decoder: util.TextDecoder = util.TextDecoder.create('utf-8');

  private tcp: socket.TCPSocket | null = null;
  private connected: boolean = false;
  private connecting: boolean = false;
  private stopped: boolean = false;
  private reconnectTimer: number = -1;

  // 帧解析状态机
  private pendingBuf: Uint8Array = new Uint8Array(0);
  private readingPayload: boolean = false;
  private curType: number = 0;
  private curName: string = '';
  private curRemaining: number = 0;
  private curTargetFile: fs.File | null = null;
  private curTargetPath: string = '';
  private curControlChunks: Uint8Array[] = [];

  constructor(filesDir: string, callbacks: FileBridgeCallbacks) {
    this.inboxDir = `${filesDir}/unilink_received`;
    this.callbacks = callbacks;
    this.ensureInboxDir();
  }

  public start(): void {
    this.stopped = false;
    this.ensureInboxDir();
    this.notifyInbox();
    this.tryConnect();
    if (this.reconnectTimer < 0) {
      this.reconnectTimer = setInterval(() => {
        if (!this.stopped && !this.connected && !this.connecting) {
          this.tryConnect();
        }
      }, 2500);
    }
  }

  public stop(): void {
    this.stopped = true;
    if (this.reconnectTimer >= 0) {
      clearInterval(this.reconnectTimer);
      this.reconnectTimer = -1;
    }
    this.closeSocket();
  }

  public isConnected(): boolean {
    return this.connected;
  }

  public getInboxDir(): string {
    return this.inboxDir;
  }

  public listInbox(): ReceivedFileItem[] {
    this.ensureInboxDir();
    const result: ReceivedFileItem[] = [];
    try {
      const names: string[] = fs.listFileSync(this.inboxDir);
      for (let i = 0; i < names.length; i++) {
        const name: string = names[i];
        if (name.startsWith('.')) {
          continue;
        }
        const fullPath: string = `${this.inboxDir}/${name}`;
        try {
          const st: fs.Stat = fs.statSync(fullPath);
          if (st.isFile()) {
            result.push({
              name: name,
              path: fullPath,
              size: st.size,
              mtimeMs: st.mtime * 1000
            });
          }
        } catch (e) {
          hilog.debug(DOMAIN, TAG, 'stat skip %{public}s', name);
        }
      }
    } catch (e) {
      hilog.warn(DOMAIN, TAG, 'listInbox failed: %{public}s', JSON.stringify(e));
    }
    result.sort((a: ReceivedFileItem, b: ReceivedFileItem) => b.mtimeMs - a.mtimeMs);
    return result;
  }

  public deleteInboxFile(name: string): boolean {
    const safe: string = this.sanitizeName(name);
    const fullPath: string = `${this.inboxDir}/${safe}`;
    try {
      if (fs.accessSync(fullPath)) {
        fs.unlinkSync(fullPath);
      }
      this.notifyInbox();
      return true;
    } catch (e) {
      hilog.warn(DOMAIN, TAG, 'delete failed: %{public}s', JSON.stringify(e));
      return false;
    }
  }

  /** 将用户通过系统选择器选中的文件 URI 流式发送到 Mac（落盘 ~/Downloads/UniLink）。 */
  public async sendUriToMac(uri: string, displayName?: string): Promise<string> {
    if (!this.connected || this.tcp === null) {
      throw new Error('尚未连接到 Mac 端 UniLink 文件管理窗口');
    }
    const fileName: string = this.sanitizeName(displayName ?? this.extractFileNameFromUri(uri));
    const file: fs.File = fs.openSync(uri, fs.OpenMode.READ_ONLY);
    try {
      const stat: fs.Stat = fs.statSync(file.fd);
      const totalSize: number = stat.size;
      await this.sendHeader(MSG_FILE_TO_MAC, fileName, totalSize);

      const readBuf: ArrayBuffer = new ArrayBuffer(CHUNK_SIZE);
      let offset: number = 0;
      while (offset < totalSize) {
        const toRead: number = Math.min(CHUNK_SIZE, totalSize - offset);
        const n: number = fs.readSync(file.fd, readBuf, { offset: offset, length: toRead });
        if (n <= 0) {
          break;
        }
        const chunk: ArrayBuffer = n === CHUNK_SIZE ? readBuf : readBuf.slice(0, n);
        await this.sendRaw(chunk);
        offset += n;
      }
      return fileName;
    } finally {
      try {
        fs.closeSync(file);
      } catch (e) {
      }
    }
  }

  private async sendInboxFileToMac(name: string): Promise<void> {
    const safe: string = this.sanitizeName(name);
    const fullPath: string = `${this.inboxDir}/${safe}`;
    if (!fs.accessSync(fullPath)) {
      return;
    }
    const file: fs.File = fs.openSync(fullPath, fs.OpenMode.READ_ONLY);
    try {
      const st: fs.Stat = fs.statSync(file.fd);
      await this.sendHeader(MSG_FILE_TO_MAC, safe, st.size);
      const buf: ArrayBuffer = new ArrayBuffer(CHUNK_SIZE);
      let offset: number = 0;
      while (offset < st.size) {
        const toRead: number = Math.min(CHUNK_SIZE, st.size - offset);
        const n: number = fs.readSync(file.fd, buf, { offset: offset, length: toRead });
        if (n <= 0) {
          break;
        }
        const slice: ArrayBuffer = n === CHUNK_SIZE ? buf : buf.slice(0, n);
        await this.sendRaw(slice);
        offset += n;
      }
    } finally {
      try {
        fs.closeSync(file);
      } catch (e) {
      }
    }
  }

  private tryConnect(): void {
    if (this.connecting || this.connected || this.stopped) {
      return;
    }
    this.connecting = true;
    const sock: socket.TCPSocket = socket.constructTCPSocketInstance();
    this.tcp = sock;
    this.resetParser();

    sock.on('message', (info: socket.SocketMessageInfo) => {
      const chunk: Uint8Array = new Uint8Array(info.message);
      this.onDataReceived(chunk);
    });
    sock.on('close', () => {
      this.handleDisconnected('等待 Mac 打开「文件管理」建立互传通道');
    });
    sock.on('error', (err: BusinessError) => {
      hilog.debug(DOMAIN, TAG, 'tcp error: %{public}s', JSON.stringify(err));
      this.handleDisconnected('等待 Mac 打开「文件管理」建立互传通道');
    });

    const netAddr: socket.NetAddress = {
      address: '127.0.0.1',
      port: FILE_HUB_PORT,
      family: 1
    };
    const connectOpts: socket.TCPConnectOptions = {
      address: netAddr,
      timeout: 2000
    };

    sock.connect(connectOpts).then(async () => {
      this.connecting = false;
      this.connected = true;
      this.callbacks.onConnectionChanged(true, '已连接 Mac · UniLink 无线互传就绪');
      const model: string = deviceInfo.marketName || deviceInfo.productModel || 'HarmonyOS';
      await this.sendControlFrame(MSG_HELLO, model, new Uint8Array(0));
    }).catch(() => {
      this.connecting = false;
      this.closeSocket();
      this.callbacks.onConnectionChanged(false, '未检测到 Mac 文件管理窗口（打开后自动连接）');
    });
  }

  private handleDisconnected(statusText: string): void {
    const wasConnected: boolean = this.connected;
    this.connected = false;
    this.connecting = false;
    this.closeSocket();
    if (wasConnected) {
      this.callbacks.onConnectionChanged(false, statusText);
    }
  }

  private closeSocket(): void {
    this.closeTargetFile();
    this.resetParser();
    const s: socket.TCPSocket | null = this.tcp;
    this.tcp = null;
    if (s !== null) {
      try {
        s.off('message');
        s.off('close');
        s.off('error');
        s.close();
      } catch (e) {
      }
    }
  }

  private resetParser(): void {
    this.pendingBuf = new Uint8Array(0);
    this.readingPayload = false;
    this.curType = 0;
    this.curName = '';
    this.curRemaining = 0;
    this.curControlChunks = [];
  }

  private closeTargetFile(): void {
    if (this.curTargetFile !== null) {
      try {
        fs.closeSync(this.curTargetFile);
      } catch (e) {
      }
      this.curTargetFile = null;
    }
    this.curTargetPath = '';
  }

  private onDataReceived(chunk: Uint8Array): void {
    if (chunk.byteLength === 0) {
      return;
    }
    this.pendingBuf = this.concatBytes(this.pendingBuf, chunk);

    while (true) {
      if (!this.readingPayload) {
        // 至少需要 1(type) + 4(nameLen) = 5 字节
        if (this.pendingBuf.byteLength < 5) {
          return;
        }
        const type: number = this.pendingBuf[0];
        const nameLen: number = this.readUint32BE(this.pendingBuf, 1);
        const headerTotal: number = 5 + nameLen + 8;
        if (this.pendingBuf.byteLength < headerTotal) {
          return;
        }
        const nameSlice: Uint8Array = this.pendingBuf.subarray(5, 5 + nameLen);
        const name: string = nameLen > 0 ? this.decoder.decodeToString(nameSlice) : '';
        const hi: number = this.readUint32BE(this.pendingBuf, 5 + nameLen);
        const lo: number = this.readUint32BE(this.pendingBuf, 5 + nameLen + 4);
        const payloadLen: number = hi * 4294967296 + lo;

        this.pendingBuf = this.pendingBuf.subarray(headerTotal);
        this.curType = type;
        this.curName = name;
        this.curRemaining = payloadLen;
        this.readingPayload = true;
        this.curControlChunks = [];

        if (type === MSG_FILE_TO_PHONE) {
          this.prepareIncomingFile(name);
        }
        if (payloadLen === 0) {
          this.finishFrame();
        }
      } else {
        if (this.pendingBuf.byteLength === 0) {
          return;
        }
        const take: number = Math.min(this.pendingBuf.byteLength, this.curRemaining);
        const part: Uint8Array = this.pendingBuf.subarray(0, take);
        this.pendingBuf = this.pendingBuf.subarray(take);
        this.curRemaining -= take;

        if (this.curType === MSG_FILE_TO_PHONE && this.curTargetFile !== null) {
          try {
            fs.writeSync(this.curTargetFile.fd, this.toArrayBuffer(part));
          } catch (e) {
            hilog.warn(DOMAIN, TAG, 'write chunk failed: %{public}s', JSON.stringify(e));
          }
        } else {
          this.curControlChunks.push(part.slice());
        }

        if (this.curRemaining === 0) {
          this.finishFrame();
        }
      }
    }
  }

  private prepareIncomingFile(rawName: string): void {
    this.ensureInboxDir();
    this.closeTargetFile();
    const safe: string = this.sanitizeName(rawName);
    this.curTargetPath = `${this.inboxDir}/${safe}`;
    this.curTargetFile = fs.openSync(
      this.curTargetPath,
      fs.OpenMode.CREATE | fs.OpenMode.TRUNC | fs.OpenMode.WRITE_ONLY
    );
  }

  private finishFrame(): void {
    const type: number = this.curType;
    const name: string = this.curName;
    this.readingPayload = false;

    if (type === MSG_FILE_TO_PHONE) {
      this.closeTargetFile();
      this.notifyInbox();
      this.callbacks.onNotice(`已收到 Mac 发来的文件：${this.sanitizeName(name)}`);
      this.sendControlFrame(MSG_ACK, name, new Uint8Array(0));
    } else if (type === MSG_LIST_REQ) {
      const items: ReceivedFileItem[] = this.listInbox();
      const lines: string[] = [];
      for (let i = 0; i < items.length; i++) {
        const it: ReceivedFileItem = items[i];
        lines.push(`${it.name}\t${it.size}\t${Math.floor(it.mtimeMs)}`);
      }
      const payload: Uint8Array = this.encoder.encodeInto(lines.join('\n'));
      this.sendControlFrame(MSG_LIST_RESP, '', payload);
    } else if (type === MSG_DELETE_REQ) {
      this.deleteInboxFile(name);
      this.sendControlFrame(MSG_ACK, name, new Uint8Array(0));
    } else if (type === MSG_PULL_REQ) {
      this.sendInboxFileToMac(name).catch((e: Error) => {
        hilog.warn(DOMAIN, TAG, 'pull send failed: %{public}s', e.message);
      });
    } else if (type === MSG_PING) {
      this.sendControlFrame(MSG_PONG, '', new Uint8Array(0));
    }
    this.curControlChunks = [];
  }

  private async sendControlFrame(type: number, name: string, payload: Uint8Array): Promise<void> {
    if (!this.connected || this.tcp === null) {
      return;
    }
    await this.sendHeader(type, name, payload.byteLength);
    if (payload.byteLength > 0) {
      await this.sendRaw(this.toArrayBuffer(payload));
    }
  }

  private async sendHeader(type: number, name: string, payloadLen: number): Promise<void> {
    const nameBytes: Uint8Array = name.length > 0 ? this.encoder.encodeInto(name) : new Uint8Array(0);
    const buf: ArrayBuffer = new ArrayBuffer(5 + nameBytes.byteLength + 8);
    const view: DataView = new DataView(buf);
    view.setUint8(0, type & 0xFF);
    view.setUint32(1, nameBytes.byteLength, false);
    if (nameBytes.byteLength > 0) {
      new Uint8Array(buf, 5, nameBytes.byteLength).set(nameBytes);
    }
    const hi: number = Math.floor(payloadLen / 4294967296);
    const lo: number = payloadLen >>> 0;
    view.setUint32(5 + nameBytes.byteLength, hi, false);
    view.setUint32(5 + nameBytes.byteLength + 4, lo, false);
    await this.sendRaw(buf);
  }

  private async sendRaw(data: ArrayBuffer): Promise<void> {
    if (this.tcp === null) {
      return;
    }
    const opts: socket.TCPSendOptions = { data: data };
    await this.tcp.send(opts);
  }

  private notifyInbox(): void {
    this.callbacks.onInboxChanged(this.listInbox());
  }

  private ensureInboxDir(): void {
    try {
      if (!fs.accessSync(this.inboxDir)) {
        fs.mkdirSync(this.inboxDir);
      }
    } catch (e) {
    }
  }

  private toArrayBuffer(bytes: Uint8Array): ArrayBuffer {
    const buf: ArrayBuffer = new ArrayBuffer(bytes.byteLength);
    new Uint8Array(buf).set(bytes);
    return buf;
  }

  private readUint32BE(bytes: Uint8Array, offset: number): number {
    return (((bytes[offset] << 24) >>> 0)
      | (bytes[offset + 1] << 16)
      | (bytes[offset + 2] << 8)
      | bytes[offset + 3]) >>> 0;
  }

  private concatBytes(a: Uint8Array, b: Uint8Array): Uint8Array {
    if (a.byteLength === 0) {
      return b;
    }
    const out: Uint8Array = new Uint8Array(a.byteLength + b.byteLength);
    out.set(a, 0);
    out.set(b, a.byteLength);
    return out;
  }

  private sanitizeName(raw: string): string {
    let cleaned: string = raw.trim();
    const slashIdx: number = Math.max(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'));
    if (slashIdx >= 0) {
      cleaned = cleaned.substring(slashIdx + 1);
    }
    cleaned = cleaned.replace(/[\\/:*?"<>|]/g, '_');
    return cleaned.length > 0 ? cleaned : `file_${Date.now()}`;
  }

  private extractFileNameFromUri(uri: string): string {
    let decoded: string = uri;
    try {
      decoded = decodeURIComponent(uri);
    } catch (e) {
    }
    const slash: number = decoded.lastIndexOf('/');
    return slash >= 0 ? decoded.substring(slash + 1) : `file_${Date.now()}`;
  }
}
