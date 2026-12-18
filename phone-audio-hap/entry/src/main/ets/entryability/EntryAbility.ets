/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 * Licensed under the Apache License, Version 2.0.
 */

import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { window } from '@kit.ArkUI';
import unilinkAudio from 'libentry.so';
import { BackgroundKeeper } from '../audio/BackgroundKeeper';
import { VolumeController } from '../audio/VolumeController';

const TAG: string = 'UniLinkCompanion';
const DOMAIN: number = 0x0001;
const ACTION_START_AUDIO: string = 'startAudio';
const ACTION_STOP_AUDIO: string = 'stopAudio';
const ACTION_RESTORE_VOLUME: string = 'restoreVolume';
const DEFAULT_AUDIO_PORT: number = 19960;

/**
 * UniLink 伴侣主入口（纯自研 Apache-2.0）：
 * - 默认打开 / 系统分享唤起：展示无线文件互传与状态主界面（pages/Index）并入队待发 URI；
 * - 桌面端传声指令（--ps unilinkAction startAudio）：启动原生内录推流引擎，授权后静音手机外放并退后台保活；
 * - 桌面端恢复指令（--ps unilinkAction restoreVolume --pi volumeLevel <n>）：停止内录、恢复媒体音量并退出。
 */
export default class EntryAbility extends UIAbility {
  private readonly bgKeeper: BackgroundKeeper = new BackgroundKeeper();
  private readonly volumeCtrl: VolumeController = new VolumeController();
  private backgroundAudioLaunch: boolean = false;
  private restoringAndExiting: boolean = false;
  private windowStage: window.WindowStage | null = null;

  onCreate(want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(DOMAIN, TAG, 'onCreate want=%{public}s', JSON.stringify(want.parameters));
    this.bindNativeCallbacks();
    this.dispatchWant(want, true);
  }

  onNewWant(want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(DOMAIN, TAG, 'onNewWant want=%{public}s', JSON.stringify(want.parameters));
    this.dispatchWant(want, false);
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    this.windowStage = windowStage;
    if (this.restoringAndExiting) {
      this.terminateSelfSafely();
      return;
    }
    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(DOMAIN, TAG, 'loadContent pages/Index failed: %{public}s', JSON.stringify(err));
        return;
      }
      if (this.backgroundAudioLaunch) {
        setTimeout(() => {
          this.moveToBackgroundSafely();
        }, 900);
      }
    });
  }

  onDestroy(): void {
    unilinkAudio.stopStream();
    this.bgKeeper.release(this.context);
  }

  private bindNativeCallbacks(): void {
    unilinkAudio.onCaptureConsent(() => {
      hilog.info(DOMAIN, TAG, 'audio capture consented by user');
      this.volumeCtrl.muteSpeakerForStreaming();
      setTimeout(() => {
        this.moveToBackgroundSafely();
      }, 300);
    });
    unilinkAudio.onStreamClosed(() => {
      hilog.info(DOMAIN, TAG, 'audio stream stopped');
      this.bgKeeper.release(this.context);
    });
  }

  private dispatchWant(want: Want, coldStart: boolean): void {
    const action: string = this.readStringParam(want, 'unilinkAction');
    if (action === ACTION_STOP_AUDIO) {
      this.restoringAndExiting = true;
      this.stopAudioOnly();
      return;
    }
    if (action === ACTION_RESTORE_VOLUME) {
      this.restoringAndExiting = true;
      const level: number = this.readIntParam(want, 'volumeLevel', -1);
      this.stopAudioAndRestore(level);
      return;
    }

    if (action === ACTION_START_AUDIO) {
      this.backgroundAudioLaunch = true;
      const port: number = this.readIntParam(want, 'audioPort', DEFAULT_AUDIO_PORT);
      this.beginAudioStreaming(port);
      if (!coldStart) {
        setTimeout(() => {
          this.moveToBackgroundSafely();
        }, 400);
      }
      return;
    }

    // 常规打开或系统分享文件
    this.backgroundAudioLaunch = false;
    this.enqueueSharedFiles(want);
  }

  private beginAudioStreaming(port: number): void {
    this.bgKeeper.acquire(this.context);
    const started: boolean = unilinkAudio.startStream(port);
    hilog.info(DOMAIN, TAG, 'startStream(port=%{public}d) -> %{public}s', port, String(started));
  }

  private async stopAudioOnly(): Promise<void> {
    unilinkAudio.stopStream();
    await this.bgKeeper.release(this.context);
    this.terminateSelfSafely();
  }

  private async stopAudioAndRestore(level: number): Promise<void> {
    unilinkAudio.stopStream();
    await this.bgKeeper.release(this.context);
    await this.volumeCtrl.restoreMediaVolume(level);
    this.terminateSelfSafely();
  }

  private moveToBackgroundSafely(): void {
    try {
      this.context.moveAbilityToBackground().catch((err: Error) => {
        hilog.debug(DOMAIN, TAG, 'moveAbilityToBackground skipped: %{public}s', String(err));
      });
    } catch (err) {
      hilog.debug(DOMAIN, TAG, 'moveAbilityToBackground unavailable: %{public}s', String(err));
    }
  }

  private terminateSelfSafely(): void {
    try {
      this.context.terminateSelf().catch((err: Error) => {
        hilog.debug(DOMAIN, TAG, 'terminateSelf failed: %{public}s', String(err));
      });
    } catch (err) {
      hilog.debug(DOMAIN, TAG, 'terminateSelf error: %{public}s', String(err));
    }
  }

  private readStringParam(want: Want, key: string): string {
    const params = want.parameters;
    if (!params) {
      return '';
    }
    const raw = params[key];
    return raw !== undefined && raw !== null ? String(raw) : '';
  }

  private readIntParam(want: Want, key: string, fallback: number): number {
    const raw: string = this.readStringParam(want, key);
    if (raw.length === 0) {
      return fallback;
    }
    const parsed: number = Number.parseInt(raw, 10);
    return Number.isNaN(parsed) ? fallback : parsed;
  }

  private enqueueSharedFiles(want: Want): void {
    const collected: string[] = [];
    if (want.uri && want.uri.length > 0) {
      collected.push(want.uri);
    }
    const params = want.parameters;
    if (params) {
      const streamVal = params['ability.params.stream'];
      if (Array.isArray(streamVal)) {
        for (let i = 0; i < streamVal.length; i++) {
          const item: string = String(streamVal[i]);
          if (item.length > 0 && collected.indexOf(item) < 0) {
            collected.push(item);
          }
        }
      } else if (typeof streamVal === 'string' && streamVal.length > 0) {
        if (collected.indexOf(streamVal) < 0) {
          collected.push(streamVal);
        }
      }
    }
    if (collected.length === 0) {
      return;
    }
    const existing: string[] = AppStorage.get<string[]>('pendingShareUris') ?? [];
    const merged: string[] = existing.slice();
    for (let i = 0; i < collected.length; i++) {
      merged.push(collected[i]);
    }
    AppStorage.setOrCreate<string[]>('pendingShareUris', merged);
  }
}
