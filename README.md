# ✦ 哈基米手机桌宠 (HakimiPet Android)

复刻「大肥鱼桌宠 (dsh-pet)」物理互动手感的独立安卓桌宠 App，已直接内置 3 张透明底白丝哈基米高清立绘。

## 功能特点
- 纯透明无边框全局悬浮窗，支持小米澎湃 OS / MIUI 前台保活
- 分部位触控互动：摸猫耳呼噜、戳脸破防、戳白丝专属台词、双击投喂冰镇蜂蜜水
- 复刻大肥鱼物理手感：按住甩出可沿屏幕四边物理反弹 + 可选重力感应倾斜滑动
- 长按 0.6 秒呼出迷你菜单：随时缩小、放大、锁定位置、关闭

## 零电脑编译成 APK（手机直接用 GitHub Actions 打包）
1. 登录 GitHub，新建一个仓库（Public 或 Private 都可以）。
2. 把本压缩包解压后的所有文件上传到该仓库（确保 `.github/workflows/build-apk.yml` 在仓库根目录）。
3. 进入仓库顶部的 **Actions** 页面，等待约 2 分钟编译完成。
4. 点进最新的绿色构建记录，在底部 **Artifacts** 点击下载 **HakimiPet-APK**，解压出 `app-debug.apk` 直接安装到小米手机即可。

## 电脑编译（Android Studio）
用 Android Studio 打开本文件夹，等待 Gradle 同步完成后点击 `Build -> Build Bundle(s) / APK(s) -> Build APK(s)` 即可。
