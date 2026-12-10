#!/usr/bin/env bash
# 一键编译（并自动安装）手机端传声组件（需要先安装 DevEco Studio 并在 Signing Configs 完成一次自动签名）
set -euo pipefail
cd "$(dirname "$0")"

if [ -d "/Applications/DevEco-Studio.app/Contents" ]; then
  DEVECO="/Applications/DevEco-Studio.app/Contents"
elif [ -d "$HOME/Applications/DevEco-Studio.app/Contents" ]; then
  DEVECO="$HOME/Applications/DevEco-Studio.app/Contents"
elif [ -d "$HOME/devtools/deveco" ]; then
  DEVECO="$HOME/devtools/deveco"
else
  echo "错误：未找到 DevEco-Studio.app，请先安装华为官方免费的 DevEco Studio (macOS arm64 版)" >&2
  exit 1
fi

export DEVECO_SDK_HOME="$DEVECO/sdk"
export JAVA_HOME="$DEVECO/jbr/Contents/Home"
export NODE_HOME="$DEVECO/tools/node"
export PATH="$JAVA_HOME/bin:$DEVECO/tools/node/bin:$DEVECO/tools/ohpm/bin:$DEVECO/tools/hvigor/bin:$PATH"
unset NODE_OPTIONS || true

if [ "${1:-}" = "clean" ]; then
  rm -rf entry/build entry/.cxx
fi

ohpm install --all
hvigorw assembleHap --mode module -p product=default --no-daemon

SIGNED_HAP="entry/build/default/outputs/default/entry-default-signed.hap"
UNSIGNED_HAP="entry/build/default/outputs/default/entry-default-unsigned.hap"

if [ -f "$SIGNED_HAP" ]; then
  mkdir -p "$HOME/.hnscrcpy/audio"
  cp "$SIGNED_HAP" "$HOME/.hnscrcpy/audio/entry-default-signed.hap"
  echo "✅ 已生成签名安装包并同步至 ~/.hnscrcpy/audio/entry-default-signed.hap"

  HDC_BIN="$HOME/.hnscrcpy/tools/mac-arm64/hdc"
  if [ -x "$HDC_BIN" ]; then
    TARGET=$("$HDC_BIN" list targets | head -n 1 | tr -d '\r\n' || true)
    if [ -n "$TARGET" ] && [[ "$TARGET" != *"Empty"* ]]; then
      echo "==> 检测到在线手机 ($TARGET)，正在自动安装…"
      "$HDC_BIN" -t "$TARGET" install -r "$SIGNED_HAP"
      echo "✅ 手机端传声组件安装完成！现在重新打开 HarmonyRemote 投屏窗口即可自动听声。"
    fi
  fi
elif [ -f "$UNSIGNED_HAP" ]; then
  echo "⚠️ 已编译未签名包：$UNSIGNED_HAP"
  echo "请在 DevEco Studio 中打开本目录 -> File -> Project Structure -> Signing Configs 勾选 Automatically generate signature 后再构建。"
fi
