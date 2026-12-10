/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 * Licensed under the Apache License, Version 2.0.
 */

import { audio } from '@kit.AudioKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const TAG: string = 'UniLinkVolume';
const DOMAIN: number = 0x0001;

/**
 * 鸿蒙设备媒体音量控制器：
 * 在内录授权生效后将手机本地外放静音，并在桌面端断开声音同步时恢复到目标音量。
 */
export class VolumeController {
  private lastMutedOriginal: number = -1;

  public async muteSpeakerForStreaming(): Promise<void> {
    try {
      const mgr: audio.AudioManager = audio.getAudioManager();
      const current: number = await mgr.getVolume(audio.AudioVolumeType.MEDIA);
      if (current > 0) {
        this.lastMutedOriginal = current;
      }
      await mgr.setVolume(audio.AudioVolumeType.MEDIA, 0);
      hilog.info(DOMAIN, TAG, 'muted speaker media volume (saved=%{public}d)', this.lastMutedOriginal);
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'mute speaker failed: %{public}s', String(err));
    }
  }

  public async restoreMediaVolume(requestedLevel: number): Promise<void> {
    const target: number = requestedLevel >= 0 ? requestedLevel : this.lastMutedOriginal;
    if (target < 0) {
      return;
    }
    try {
      const mgr: audio.AudioManager = audio.getAudioManager();
      const maxVol: number = await mgr.getMaxVolume(audio.AudioVolumeType.MEDIA);
      const clamped: number = Math.max(0, Math.min(maxVol, target));
      await mgr.setVolume(audio.AudioVolumeType.MEDIA, clamped);
      hilog.info(DOMAIN, TAG, 'restored media volume to %{public}d', clamped);
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'restore media volume failed: %{public}s', String(err));
    }
  }
}
