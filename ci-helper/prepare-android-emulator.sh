#!/usr/bin/env bash
#
# 在 android-emulator-runner 启动模拟器之后、运行 instrumented test 之前执行.

set -u

# 系统错误对话框 ("应用无响应"、"应用已停止") 是盖在测试窗口之上的系统窗口:
# 它拿走窗口焦点, 之后注入给测试窗口的输入全部被丢弃, 此后依赖焦点或输入的 UI 测试全部失败.
# 关闭对话框后, 系统直接结束无响应的应用, 不再等待用户选择.
adb shell settings put global hide_error_dialogs 1

list_anr_dialogs() {
  adb shell dumpsys window windows | grep -o 'Application Not Responding: [A-Za-z0-9_.]*' | sed 's/.*: //' | sort -u
}

is_persistent() {
  adb shell dumpsys package "$1" | grep ' flags=\[.* PERSISTENT ' > /dev/null
}

# 上面的设置不影响已经弹出的对话框, 它们随对应进程一起关闭. 模拟器开机期间负载高, 对话框可能在脚本运行之前就弹出:
# - System UI 没有在时限内完成启动;
# - runner 在开机完成后立即发送解锁按键, 此时 launcher 可能还没有获得焦点的窗口, 按键分发超时.
#
# am force-stop 跳过 System UI 这样的常驻进程, 只能用 am crash 结束它们, 系统随后重新启动.
# am crash 由目标进程自己执行, 对仍然卡住的进程不会立即生效, 所以要等到对话框消失.
for _ in $(seq 1 30); do
  anr_packages=$(list_anr_dialogs)
  [ -z "$anr_packages" ] && break
  for package in $anr_packages; do
    echo "Stopping $package, which is showing an ANR dialog"
    if is_persistent "$package"; then
      adb shell am crash "$package"
    else
      adb shell am force-stop "$package"
    fi
  done
  sleep 1
done

anr_packages=$(list_anr_dialogs)
if [ -n "$anr_packages" ]; then
  echo "::warning::ANR dialogs are still showing, UI tests that need window focus will fail: $anr_packages"
fi

exit 0
