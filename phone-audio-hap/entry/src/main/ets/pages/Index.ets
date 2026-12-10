import { common } from '@kit.AbilityKit';
import { fileIo as fs, picker } from '@kit.CoreFileKit';
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { promptAction } from '@kit.ArkUI';
import { FileBridge, ReceivedFileItem } from '../files/FileBridge';

/**
 * UniLink 伴侣主界面（鸿蒙 6.0 / NEXT）：
 * 集系统音频同步状态与双向无线文件互传（相册/文档发往 Mac + Mac 推送收件箱保存）于一体。
 */
@Entry
@Component
struct Index {
  @State macConnected: boolean = false;
  @State linkStatus: string = '等待 Mac 端打开「文件管理」自动连接…';
  @State transferBusy: boolean = false;
  @State transferHint: string = '';
  @State receivedFiles: ReceivedFileItem[] = [];
  @StorageLink('pendingShareUris') @Watch('onPendingShareChanged') pendingShareUris: string[] = [];

  private bridge: FileBridge | null = null;

  aboutToAppear(): void {
    const ctx: common.UIAbilityContext = getContext(this) as common.UIAbilityContext;
    this.bridge = new FileBridge(ctx.filesDir, {
      onConnectionChanged: (connected: boolean, statusText: string) => {
        this.macConnected = connected;
        this.linkStatus = statusText;
        if (connected) {
          this.flushPendingShareUris();
        }
      },
      onInboxChanged: (items: ReceivedFileItem[]) => {
        this.receivedFiles = items;
      },
      onNotice: (message: string) => {
        this.showToast(message);
      }
    });
    this.bridge.start();
    if (this.pendingShareUris.length > 0) {
      this.transferHint = `已接收 ${this.pendingShareUris.length} 个系统分享文件，连上 Mac 后将自动无线发送…`;
    }
  }

  private onPendingShareChanged(): void {
    if (this.pendingShareUris.length > 0) {
      if (this.macConnected) {
        this.flushPendingShareUris();
      } else {
        this.transferHint = `已接收 ${this.pendingShareUris.length} 个系统分享文件，请在 Mac 打开文件管理自动发送…`;
      }
    }
  }

  private flushPendingShareUris(): void {
    if (this.transferBusy || !this.macConnected || this.pendingShareUris.length === 0) {
      return;
    }
    const batch: string[] = this.pendingShareUris.slice();
    this.pendingShareUris = [];
    this.sendUriBatch(batch);
  }

  aboutToDisappear(): void {
    if (this.bridge !== null) {
      this.bridge.stop();
      this.bridge = null;
    }
  }

  private showToast(msg: string): void {
    try {
      promptAction.showToast({ message: msg, duration: 2200 });
    } catch (e) {
    }
  }

  private formatSize(bytes: number): string {
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  /** 从系统相册多选照片/视频无线发往 Mac ~/Downloads/UniLink */
  private async sendPhotosToMac(): Promise<void> {
    if (this.bridge === null || !this.macConnected) {
      this.showToast('请先在 Mac 端 UniLink 点击本设备的「文件」按钮');
      return;
    }
    try {
      const opts: photoAccessHelper.PhotoSelectOptions = new photoAccessHelper.PhotoSelectOptions();
      opts.MIMEType = photoAccessHelper.PhotoViewMIMETypes.IMAGE_VIDEO_TYPE;
      opts.maxSelectNumber = 20;
      const photoPicker: photoAccessHelper.PhotoViewPicker = new photoAccessHelper.PhotoViewPicker();
      const result: photoAccessHelper.PhotoSelectResult = await photoPicker.select(opts);
      const uris: string[] = result.photoUris;
      if (uris.length === 0) {
        return;
      }
      await this.sendUriBatch(uris);
    } catch (e) {
      this.showToast('选择照片已取消或失败');
    }
  }

  /** 从系统文件管理多选任意文档/压缩包无线发往 Mac */
  private async sendDocumentsToMac(): Promise<void> {
    if (this.bridge === null || !this.macConnected) {
      this.showToast('请先在 Mac 端 UniLink 点击本设备的「文件」按钮');
      return;
    }
    try {
      const ctx: common.UIAbilityContext = getContext(this) as common.UIAbilityContext;
      const opts: picker.DocumentSelectOptions = new picker.DocumentSelectOptions();
      opts.maxSelectNumber = 20;
      const docPicker: picker.DocumentViewPicker = new picker.DocumentViewPicker(ctx);
      const uris: string[] = await docPicker.select(opts);
      if (uris.length === 0) {
        return;
      }
      await this.sendUriBatch(uris);
    } catch (e) {
      this.showToast('选择文件已取消或失败');
    }
  }

  private async sendUriBatch(uris: string[]): Promise<void> {
    if (this.bridge === null) {
      return;
    }
    this.transferBusy = true;
    let okCount: number = 0;
    try {
      for (let i = 0; i < uris.length; i++) {
        this.transferHint = `正在无线发送到 Mac (${i + 1}/${uris.length})…`;
        await this.bridge.sendUriToMac(uris[i]);
        okCount++;
      }
      this.showToast(`✅ 已成功发送 ${okCount} 个文件到 Mac`);
    } catch (e) {
      this.showToast(`已发送 ${okCount} 个，中断：${(e as Error).message}`);
    } finally {
      this.transferBusy = false;
      this.transferHint = '';
    }
  }

  /** 将 Mac 发来的文件一键另存到手机「文件管理 / 下载」公共目录 */
  private async saveToPhoneFiles(item: ReceivedFileItem): Promise<void> {
    try {
      const ctx: common.UIAbilityContext = getContext(this) as common.UIAbilityContext;
      const saveOpts: picker.DocumentSaveOptions = new picker.DocumentSaveOptions();
      saveOpts.newFileNames = [item.name];
      const docPicker: picker.DocumentViewPicker = new picker.DocumentViewPicker(ctx);
      const savedUris: string[] = await docPicker.save(saveOpts);
      if (savedUris.length === 0) {
        return;
      }
      const src: fs.File = fs.openSync(item.path, fs.OpenMode.READ_ONLY);
      const dst: fs.File = fs.openSync(savedUris[0], fs.OpenMode.WRITE_ONLY | fs.OpenMode.TRUNC);
      try {
        const buf: ArrayBuffer = new ArrayBuffer(65536);
        let offset: number = 0;
        const total: number = fs.statSync(src.fd).size;
        while (offset < total) {
          const n: number = fs.readSync(src.fd, buf, { offset: offset, length: Math.min(65536, total - offset) });
          if (n <= 0) {
            break;
          }
          fs.writeSync(dst.fd, n === 65536 ? buf : buf.slice(0, n));
          offset += n;
        }
      } finally {
        fs.closeSync(src);
        fs.closeSync(dst);
      }
      this.showToast(`✅ 已保存 ${item.name} 到手机文件管理`);
    } catch (e) {
      this.showToast('保存取消或失败');
    }
  }

  build() {
    Column() {
      // 顶部品牌与联机状态卡片
      Column() {
        Row() {
          Image($r('app.media.startIcon'))
            .width(46)
            .height(46)
            .borderRadius(12)
          Column() {
            Text('UniLink 伴侣')
              .fontSize(20)
              .fontWeight(FontWeight.Bold)
              .fontColor('#111827')
            Text('声音同步 · 无线文件互传')
              .fontSize(12)
              .fontColor('#6B7280')
              .margin({ top: 2 })
          }
          .alignItems(HorizontalAlign.Start)
          .margin({ left: 12 })

          Blank()

          Text(this.macConnected ? '已联机' : '待连接')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.macConnected ? '#047857' : '#6B7280')
            .backgroundColor(this.macConnected ? '#D1FAE5' : '#E5E7EB')
            .padding({ left: 10, right: 10, top: 4, bottom: 4 })
            .borderRadius(12)
        }
        .width('100%')

        Row() {
          Row()
            .width(8)
            .height(8)
            .borderRadius(4)
            .backgroundColor(this.macConnected ? '#10B981' : '#9CA3AF')
          Text(this.transferBusy ? this.transferHint : this.linkStatus)
            .fontSize(12.5)
            .fontColor('#4B5563')
            .margin({ left: 8 })
            .layoutWeight(1)
        }
        .width('100%')
        .margin({ top: 14 })
        .padding({ left: 12, right: 12, top: 10, bottom: 10 })
        .backgroundColor('#F3F4F6')
        .borderRadius(10)
      }
      .width('100%')
      .padding(18)
      .backgroundColor('#FFFFFF')
      .borderRadius(18)
      .shadow({ radius: 14, color: '#14000000', offsetY: 4 })

      // 快捷发送大按钮卡片行
      Row({ space: 12 }) {
        Column() {
          Text('🖼')
            .fontSize(28)
          Text('发照片到 Mac')
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF')
            .margin({ top: 6 })
          Text('相册原图 / 视频')
            .fontSize(11.5)
            .fontColor('#DBEAFE')
            .margin({ top: 2 })
        }
        .layoutWeight(1)
        .padding({ top: 18, bottom: 18, left: 12, right: 12 })
        .backgroundColor(this.macConnected ? '#2563EB' : '#93C5FD')
        .borderRadius(16)
        .onClick(() => {
          if (!this.transferBusy) {
            this.sendPhotosToMac();
          }
        })

        Column() {
          Text('📁')
            .fontSize(28)
          Text('发文件到 Mac')
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#111827')
            .margin({ top: 6 })
          Text('文档 / 压缩包 / 任意文件')
            .fontSize(11.5)
            .fontColor('#6B7280')
            .margin({ top: 2 })
        }
        .layoutWeight(1)
        .padding({ top: 18, bottom: 18, left: 12, right: 12 })
        .backgroundColor('#FFFFFF')
        .borderRadius(16)
        .border({ width: 1, color: '#E5E7EB' })
        .onClick(() => {
          if (!this.transferBusy) {
            this.sendDocumentsToMac();
          }
        })
      }
      .width('100%')
      .margin({ top: 14 })

      // 已接收来自 Mac 的文件列表卡片
      Column() {
        Row() {
          Text('来自 Mac 的文件')
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#111827')
          Blank()
          Text(`${this.receivedFiles.length} 项`)
            .fontSize(12)
            .fontColor('#9CA3AF')
        }
        .width('100%')
        .margin({ bottom: 10 })

        if (this.receivedFiles.length === 0) {
          Column() {
            Text('暂无接收文件')
              .fontSize(13.5)
              .fontColor('#6B7280')
            Text('在 Mac 端「文件管理」中拖拽文件即可无线发到这里')
              .fontSize(11.5)
              .fontColor('#9CA3AF')
              .margin({ top: 4 })
          }
          .width('100%')
          .padding({ top: 26, bottom: 26 })
        } else {
          List({ space: 8 }) {
            ForEach(this.receivedFiles, (item: ReceivedFileItem) => {
              ListItem() {
                Row() {
                  Column() {
                    Text(item.name)
                      .fontSize(13.5)
                      .fontWeight(FontWeight.Medium)
                      .fontColor('#1F2937')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    Text(this.formatSize(item.size))
                      .fontSize(11.5)
                      .fontColor('#9CA3AF')
                      .margin({ top: 2 })
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  Button('存到手机')
                    .fontSize(12)
                    .height(30)
                    .backgroundColor('#EFF6FF')
                    .fontColor('#2563EB')
                    .borderRadius(8)
                    .margin({ left: 8 })
                    .onClick(() => {
                      this.saveToPhoneFiles(item);
                    })

                  Button('删')
                    .fontSize(12)
                    .height(30)
                    .backgroundColor('#FEF2F2')
                    .fontColor('#DC2626')
                    .borderRadius(8)
                    .margin({ left: 6 })
                    .onClick(() => {
                      if (this.bridge !== null) {
                        this.bridge.deleteInboxFile(item.name);
                      }
                    })
                }
                .width('100%')
                .padding({ left: 12, right: 10, top: 10, bottom: 10 })
                .backgroundColor('#F9FAFB')
                .borderRadius(12)
              }
            }, (item: ReceivedFileItem) => `${item.name}_${item.mtimeMs}`)
          }
          .layoutWeight(1)
          .width('100%')
        }
      }
      .width('100%')
      .layoutWeight(1)
      .margin({ top: 14 })
      .padding(16)
      .backgroundColor('#FFFFFF')
      .borderRadius(18)

      Text('投屏声音同步在后台自动运行 · 保持原包名签名无需重新配置')
        .fontSize(11)
        .fontColor('#9CA3AF')
        .margin({ top: 10 })
    }
    .width('100%')
    .height('100%')
    .padding({ left: 16, right: 16, top: 44, bottom: 18 })
    .backgroundColor('#F3F4F6')
  }
}
