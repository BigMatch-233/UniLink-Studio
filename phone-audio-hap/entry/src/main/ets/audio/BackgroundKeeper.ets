/*
 * Copyright 2026 BigMatch-233 & UniLink Studio Contributors
 * Licensed under the Apache License, Version 2.0.
 */

import { common, wantAgent } from '@kit.AbilityKit';
import { backgroundTaskManager } from '@kit.BackgroundTasksKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const TAG: string = 'UniLinkBgKeeper';
const DOMAIN: number = 0x0001;

/**
 * 申请并释放 AUDIO_RECORDING 长时任务，确保伴侣退到后台后音频内录推流不被系统挂起。
 */
export class BackgroundKeeper {
  private active: boolean = false;

  public async acquire(ctx: common.UIAbilityContext): Promise<void> {
    if (this.active) {
      return;
    }
    try {
      const agentInfo: wantAgent.WantAgentInfo = {
        wants: [
          {
            bundleName: ctx.abilityInfo.bundleName,
            abilityName: ctx.abilityInfo.name
          }
        ],
        actionType: wantAgent.OperationType.START_ABILITY,
        requestCode: 1001,
        actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
      };
      const agent = await wantAgent.getWantAgent(agentInfo);
      await backgroundTaskManager.startBackgroundRunning(
        ctx,
        backgroundTaskManager.BackgroundMode.AUDIO_RECORDING,
        agent
      );
      this.active = true;
      hilog.info(DOMAIN, TAG, 'background audio task acquired');
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'acquire background task failed: %{public}s', String(err));
    }
  }

  public async release(ctx: common.UIAbilityContext): Promise<void> {
    if (!this.active) {
      return;
    }
    this.active = false;
    try {
      await backgroundTaskManager.stopBackgroundRunning(ctx);
      hilog.info(DOMAIN, TAG, 'background audio task released');
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'release background task failed: %{public}s', String(err));
    }
  }
}
