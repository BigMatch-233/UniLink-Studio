#import <Cocoa/Cocoa.h>
#import <AVFoundation/AVFoundation.h>
#import <MediaPlayer/MediaPlayer.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"

// Java callback action codes (must match com.hnscrcpy.mac.MacNativeBridge)
static const jint ACTION_MEDIA_TOGGLE_PLAY_PAUSE = 1;
static const jint ACTION_MEDIA_PLAY              = 2;
static const jint ACTION_MEDIA_PAUSE             = 3;
static const jint ACTION_MEDIA_NEXT              = 4;
static const jint ACTION_MEDIA_PREVIOUS          = 5;
static const jint ACTION_SHOW_MAIN_WINDOW        = 10;
static const jint ACTION_QUIT_APP                = 11;
static const jint ACTION_RESTORE_MIRROR_FOCUS    = 12;

static JavaVM *gJvm = NULL;
static jclass gBridgeClass = NULL;
static jmethodID gCallbackMethod = NULL;

static NSStatusItem *gStatusItem = nil;
static id gStatusMenuTarget = nil;
static AVAudioPlayer *gSilentPlayer = nil;
static BOOL gCommandsRegistered = NO;
static BOOL gHasClaimedNowPlaying = NO;

static id gToggleTarget = nil;
static id gPlayTarget = nil;
static id gPauseTarget = nil;
static id gNextTarget = nil;
static id gPrevTarget = nil;

static void notifyJavaAction(jint actionCode) {
    if (gJvm == NULL || gBridgeClass == NULL || gCallbackMethod == NULL) {
        return;
    }
    JNIEnv *env = NULL;
    jint state = (*gJvm)->GetEnv(gJvm, (void **)&env, JNI_VERSION_10);
    BOOL attachedHere = NO;
    if (state == JNI_EDETACHED) {
        if ((*gJvm)->AttachCurrentThreadAsDaemon(gJvm, (void **)&env, NULL) != JNI_OK) {
            return;
        }
        attachedHere = YES;
    } else if (state != JNI_OK || env == NULL) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, gBridgeClass, gCallbackMethod, actionCode);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }

    if (attachedHere) {
        (*gJvm)->DetachCurrentThread(gJvm);
    }
}

@interface HarmonyStatusMenuTarget : NSObject
- (void)onShowMain:(id)sender;
- (void)onTogglePlayPause:(id)sender;
- (void)onPreviousTrack:(id)sender;
- (void)onNextTrack:(id)sender;
- (void)onQuitApp:(id)sender;
@end

@implementation HarmonyStatusMenuTarget
- (void)onShowMain:(id)sender {
    notifyJavaAction(ACTION_SHOW_MAIN_WINDOW);
}
- (void)onTogglePlayPause:(id)sender {
    notifyJavaAction(ACTION_MEDIA_TOGGLE_PLAY_PAUSE);
}
- (void)onPreviousTrack:(id)sender {
    notifyJavaAction(ACTION_MEDIA_PREVIOUS);
}
- (void)onNextTrack:(id)sender {
    notifyJavaAction(ACTION_MEDIA_NEXT);
}
- (void)onQuitApp:(id)sender {
    notifyJavaAction(ACTION_QUIT_APP);
}
@end

static NSData *createSilentWavData(void) {
    const uint32_t sampleRate = 8000;
    const uint16_t channels = 1;
    const uint16_t bitsPerSample = 16;
    const uint32_t pcmBytes = sampleRate * channels * (bitsPerSample / 8); // 1 second = 16000 bytes
    const uint32_t totalSize = 44 + pcmBytes;

    NSMutableData *data = [NSMutableData dataWithLength:totalSize];
    uint8_t *buf = (uint8_t *)[data mutableBytes];
    memset(buf, 0, totalSize);

    memcpy(buf + 0, "RIFF", 4);
    uint32_t riffChunkSize = totalSize - 8;
    memcpy(buf + 4, &riffChunkSize, 4);
    memcpy(buf + 8, "WAVE", 4);
    memcpy(buf + 12, "fmt ", 4);
    uint32_t fmtSize = 16;
    uint16_t audioFormat = 1; // PCM
    uint32_t byteRate = sampleRate * channels * (bitsPerSample / 8);
    uint16_t blockAlign = channels * (bitsPerSample / 8);
    memcpy(buf + 16, &fmtSize, 4);
    memcpy(buf + 20, &audioFormat, 2);
    memcpy(buf + 22, &channels, 2);
    memcpy(buf + 24, &sampleRate, 4);
    memcpy(buf + 28, &byteRate, 4);
    memcpy(buf + 32, &blockAlign, 2);
    memcpy(buf + 34, &bitsPerSample, 2);
    memcpy(buf + 36, "data", 4);
    memcpy(buf + 40, &pcmBytes, 4);
    return data;
}

static void ensureSilentAudioActive(void) {
    if (gSilentPlayer == nil) {
        NSData *wav = createSilentWavData();
        NSError *err = nil;
        gSilentPlayer = [[AVAudioPlayer alloc] initWithData:wav error:&err];
        if (gSilentPlayer != nil) {
            gSilentPlayer.volume = 0.0f;
            gSilentPlayer.numberOfLoops = -1;
            [gSilentPlayer prepareToPlay];
        }
    }
    if (gSilentPlayer != nil && ![gSilentPlayer isPlaying]) {
        [gSilentPlayer play];
    }
}

static void registerRemoteCommandsIfNeeded(void) {
    if (gCommandsRegistered) {
        return;
    }
    MPRemoteCommandCenter *cc = [MPRemoteCommandCenter sharedCommandCenter];

    // Disable podcast-style skip/seek commands so Control Center displays Prev/Next track icons
    cc.skipForwardCommand.enabled = NO;
    cc.skipBackwardCommand.enabled = NO;
    cc.seekForwardCommand.enabled = NO;
    cc.seekBackwardCommand.enabled = NO;
    cc.changePlaybackPositionCommand.enabled = NO;

    cc.togglePlayPauseCommand.enabled = YES;
    gToggleTarget = [cc.togglePlayPauseCommand addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent * _Nonnull event) {
        notifyJavaAction(ACTION_MEDIA_TOGGLE_PLAY_PAUSE);
        return MPRemoteCommandHandlerStatusSuccess;
    }];

    cc.playCommand.enabled = YES;
    gPlayTarget = [cc.playCommand addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent * _Nonnull event) {
        notifyJavaAction(ACTION_MEDIA_PLAY);
        return MPRemoteCommandHandlerStatusSuccess;
    }];

    cc.pauseCommand.enabled = YES;
    gPauseTarget = [cc.pauseCommand addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent * _Nonnull event) {
        notifyJavaAction(ACTION_MEDIA_PAUSE);
        return MPRemoteCommandHandlerStatusSuccess;
    }];

    cc.nextTrackCommand.enabled = YES;
    gNextTarget = [cc.nextTrackCommand addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent * _Nonnull event) {
        notifyJavaAction(ACTION_MEDIA_NEXT);
        return MPRemoteCommandHandlerStatusSuccess;
    }];

    cc.previousTrackCommand.enabled = YES;
    gPrevTarget = [cc.previousTrackCommand addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent * _Nonnull event) {
        notifyJavaAction(ACTION_MEDIA_PREVIOUS);
        return MPRemoteCommandHandlerStatusSuccess;
    }];

    gCommandsRegistered = YES;
}

static void unregisterRemoteCommands(void) {
    if (!gCommandsRegistered) {
        return;
    }
    MPRemoteCommandCenter *cc = [MPRemoteCommandCenter sharedCommandCenter];
    if (gToggleTarget != nil) {
        [cc.togglePlayPauseCommand removeTarget:gToggleTarget];
        gToggleTarget = nil;
    }
    if (gPlayTarget != nil) {
        [cc.playCommand removeTarget:gPlayTarget];
        gPlayTarget = nil;
    }
    if (gPauseTarget != nil) {
        [cc.pauseCommand removeTarget:gPauseTarget];
        gPauseTarget = nil;
    }
    if (gNextTarget != nil) {
        [cc.nextTrackCommand removeTarget:gNextTarget];
        gNextTarget = nil;
    }
    if (gPrevTarget != nil) {
        [cc.previousTrackCommand removeTarget:gPrevTarget];
        gPrevTarget = nil;
    }
    cc.togglePlayPauseCommand.enabled = NO;
    cc.playCommand.enabled = NO;
    cc.pauseCommand.enabled = NO;
    cc.nextTrackCommand.enabled = NO;
    cc.previousTrackCommand.enabled = NO;
    gCommandsRegistered = NO;
}

static NSImage *createStatusTemplateIcon(void) {
    NSImage *img = [NSImage imageWithSize:NSMakeSize(18.0, 18.0)
                                  flipped:NO
                           drawingHandler:^BOOL(NSRect dstRect) {
        [[NSColor blackColor] setStroke];
        [[NSColor blackColor] setFill];

        // Phone body outline
        NSBezierPath *phone = [NSBezierPath bezierPathWithRoundedRect:NSMakeRect(3.0, 2.0, 8.5, 14.0)
                                                              xRadius:2.0
                                                              yRadius:2.0];
        [phone setLineWidth:1.45];
        [phone stroke];

        // Bottom home bar dot
        NSBezierPath *bar = [NSBezierPath bezierPathWithRoundedRect:NSMakeRect(5.8, 3.6, 2.9, 1.1)
                                                            xRadius:0.5
                                                            yRadius:0.5];
        [bar fill];

        // Audio / wireless wave arcs on right side
        NSBezierPath *wave1 = [NSBezierPath bezierPath];
        [wave1 appendBezierPathWithArcWithCenter:NSMakePoint(11.5, 9.0)
                                          radius:2.4
                                      startAngle:-42.0
                                        endAngle:42.0];
        [wave1 setLineWidth:1.35];
        [wave1 setLineCapStyle:NSLineCapStyleRound];
        [wave1 stroke];

        NSBezierPath *wave2 = [NSBezierPath bezierPath];
        [wave2 appendBezierPathWithArcWithCenter:NSMakePoint(11.5, 9.0)
                                          radius:4.5
                                      startAngle:-42.0
                                        endAngle:42.0];
        [wave2 setLineWidth:1.35];
        [wave2 setLineCapStyle:NSLineCapStyleRound];
        [wave2 stroke];
        return YES;
    }];
    [img setTemplate:YES];
    return img;
}

static void restoreWindowsFocus(NSArray<NSWindow *> *windows) {
    [NSApp activateIgnoringOtherApps:YES];
    for (NSWindow *win in windows) {
        [win orderFrontRegardless];
    }
    NSWindow *primary = [windows firstObject];
    if (primary != nil) {
        [primary makeKeyAndOrderFront:nil];
    }
    notifyJavaAction(ACTION_RESTORE_MIRROR_FOCUS);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    gJvm = vm;
    return JNI_VERSION_10;
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeInit(JNIEnv *env, jclass cls) {
    if (gBridgeClass != NULL) {
        return;
    }
    gBridgeClass = (jclass)(*env)->NewGlobalRef(env, cls);
    gCallbackMethod = (*env)->GetStaticMethodID(env, gBridgeClass, "onNativeAction", "(I)V");
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeSetDockIconVisible(
        JNIEnv *env, jclass cls, jboolean visible) {
    BOOL wantVisible = (visible == JNI_TRUE);
    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            NSMutableArray<NSWindow *> *visibleWindows = [NSMutableArray array];
            for (NSWindow *win in [NSApp windows]) {
                if ([win isVisible] && ![win isMiniaturized] && [win level] < NSStatusWindowLevel) {
                    [visibleWindows addObject:win];
                }
            }

            NSApplicationActivationPolicy targetPolicy = wantVisible
                    ? NSApplicationActivationPolicyRegular
                    : NSApplicationActivationPolicyAccessory;
            if ([NSApp activationPolicy] != targetPolicy) {
                [NSApp setActivationPolicy:targetPolicy];
            }

            // Switching to Accessory causes WindowServer to hide/unfocus windows; restore on next ticks
            dispatch_async(dispatch_get_main_queue(), ^{
                restoreWindowsFocus(visibleWindows);
            });
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(80 * NSEC_PER_MSEC)),
                           dispatch_get_main_queue(), ^{
                restoreWindowsFocus(visibleWindows);
            });
        }
    });
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeSetStatusItemVisible(
        JNIEnv *env, jclass cls, jboolean visible) {
    BOOL wantVisible = (visible == JNI_TRUE);
    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            if (wantVisible) {
                if (gStatusItem != nil) {
                    return;
                }
                if (gStatusMenuTarget == nil) {
                    gStatusMenuTarget = [[HarmonyStatusMenuTarget alloc] init];
                }
                gStatusItem = [[NSStatusBar systemStatusBar] statusItemWithLength:NSSquareStatusItemLength];
                NSStatusBarButton *btn = gStatusItem.button;
                if (btn != nil) {
                    btn.image = createStatusTemplateIcon();
                    btn.toolTip = @"UniLink — 鸿蒙 & 安卓 无线远控与文件互传";
                }

                NSMenu *menu = [[NSMenu alloc] initWithTitle:@"UniLink"];
                NSMenuItem *showMain = [[NSMenuItem alloc] initWithTitle:@"显示主界面"
                                                                  action:@selector(onShowMain:)
                                                           keyEquivalent:@""];
                showMain.target = gStatusMenuTarget;
                [menu addItem:showMain];

                [menu addItem:[NSMenuItem separatorItem]];

                NSMenuItem *playPause = [[NSMenuItem alloc] initWithTitle:@"播放 / 暂停"
                                                                   action:@selector(onTogglePlayPause:)
                                                            keyEquivalent:@""];
                playPause.target = gStatusMenuTarget;
                [menu addItem:playPause];

                NSMenuItem *prev = [[NSMenuItem alloc] initWithTitle:@"上一首"
                                                              action:@selector(onPreviousTrack:)
                                                       keyEquivalent:@""];
                prev.target = gStatusMenuTarget;
                [menu addItem:prev];

                NSMenuItem *next = [[NSMenuItem alloc] initWithTitle:@"下一首"
                                                              action:@selector(onNextTrack:)
                                                       keyEquivalent:@""];
                next.target = gStatusMenuTarget;
                [menu addItem:next];

                [menu addItem:[NSMenuItem separatorItem]];

                NSMenuItem *quit = [[NSMenuItem alloc] initWithTitle:@"退出 UniLink"
                                                              action:@selector(onQuitApp:)
                                                       keyEquivalent:@"q"];
                quit.target = gStatusMenuTarget;
                [menu addItem:quit];

                gStatusItem.menu = menu;
            } else {
                if (gStatusItem != nil) {
                    [[NSStatusBar systemStatusBar] removeStatusItem:gStatusItem];
                    gStatusItem = nil;
                }
            }
        }
    });
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeUpdateNowPlaying(
        JNIEnv *env, jclass cls, jstring jTitle, jstring jSubtitle, jboolean isPlaying) {
    NSString *title = @"UniLink";
    if (jTitle != NULL) {
        const char *utf = (*env)->GetStringUTFChars(env, jTitle, NULL);
        if (utf != NULL) {
            title = [NSString stringWithUTF8String:utf];
            (*env)->ReleaseStringUTFChars(env, jTitle, utf);
        }
    }
    NSString *subtitle = @"UniLink · 手机媒体控制";
    if (jSubtitle != NULL) {
        const char *utf = (*env)->GetStringUTFChars(env, jSubtitle, NULL);
        if (utf != NULL) {
            subtitle = [NSString stringWithUTF8String:utf];
            (*env)->ReleaseStringUTFChars(env, jSubtitle, utf);
        }
    }
    BOOL playing = (isPlaying == JNI_TRUE);

    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            ensureSilentAudioActive();
            registerRemoteCommandsIfNeeded();

            MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
            NSMutableDictionary *info = [NSMutableDictionary dictionary];
            info[MPMediaItemPropertyTitle] = title;
            info[MPMediaItemPropertyArtist] = subtitle;
            info[MPNowPlayingInfoPropertyMediaType] = @(MPNowPlayingInfoMediaTypeAudio);
            info[MPNowPlayingInfoPropertyIsLiveStream] = @(YES);
            info[MPNowPlayingInfoPropertyPlaybackRate] = playing ? @(1.0) : @(0.0);
            center.nowPlayingInfo = info;

            // Claim Now Playing priority first via Playing state if starting in paused state
            if (!gHasClaimedNowPlaying && !playing) {
                center.playbackState = MPNowPlayingPlaybackStatePlaying;
            }
            gHasClaimedNowPlaying = YES;
            center.playbackState = playing
                    ? MPNowPlayingPlaybackStatePlaying
                    : MPNowPlayingPlaybackStatePaused;
        }
    });
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeDeactivateNowPlaying(
        JNIEnv *env, jclass cls) {
    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            if (gSilentPlayer != nil) {
                [gSilentPlayer stop];
            }
            gHasClaimedNowPlaying = NO;
            unregisterRemoteCommands();
            MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
            center.playbackState = MPNowPlayingPlaybackStateStopped;
            center.nowPlayingInfo = nil;
        }
    });
}

JNIEXPORT void JNICALL Java_com_hnscrcpy_mac_MacNativeBridge_nativeShutdown(
        JNIEnv *env, jclass cls) {
    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            if (gStatusItem != nil) {
                [[NSStatusBar systemStatusBar] removeStatusItem:gStatusItem];
                gStatusItem = nil;
            }
            if (gSilentPlayer != nil) {
                [gSilentPlayer stop];
                gSilentPlayer = nil;
            }
            gHasClaimedNowPlaying = NO;
            unregisterRemoteCommands();
            MPNowPlayingInfoCenter *center = [MPNowPlayingInfoCenter defaultCenter];
            center.playbackState = MPNowPlayingPlaybackStateStopped;
            center.nowPlayingInfo = nil;
        }
    });
}

#pragma clang diagnostic pop
