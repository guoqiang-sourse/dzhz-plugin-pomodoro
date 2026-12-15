# 岱宗盒子番茄钟

独立 DEX 插件，最低宿主版本码 108，需要支持后台计时接口的岱宗盒子。
在盒子中进入「插件 → 设置 → 从文件安装」，选择 [GitHub Release](https://github.com/guoqiang-sourse/dzhz-plugin-pomodoro/releases/latest) 提供的 `plugin.zip`。

专注默认为 25 分钟，短休息 5 分钟，每完成 4 轮后长休息 15 分钟。支持自定义时长、自动开始下一阶段、到期提醒和专注勿扰。宿主未获精确闹钟权限时，后台通知可能延迟。

## 构建

需要 JDK 21、Android SDK 37 和 Python 的 `cryptography`。

```sh
./gradlew :plugin:testDebugUnitTest :plugin:assembleDebug
python package.py plugin/build/outputs/apk/debug/plugin-debug.apk
```

签名私钥保存在本地 `signing/plugin-ec.pem`。后续同 ID 插件更新须使用同一把私钥和更高的 `versionCode`。私钥无需进入 ZIP 或版本库。
