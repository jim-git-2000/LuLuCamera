# 噜噜相机 LuLuCamera

Android 10 及以上手机可使用。相机、人物识别、两款角色、拍照和保存相册都能离线运行。拍后高清生成需要另行配置服务。

## 安装与使用

1. 在 [Android CI](https://github.com/jim-git-2000/LuLuCamera/actions/workflows/android.yml) 打开本次通过的构建，下载 `lulucamera-debug`，解压后在手机打开 `app-debug.apk`。如果已经取得单独的 APK，可直接打开。使用不同签名的旧内测包无法覆盖安装，卸载前先保存需要保留的照片。
2. 打开「噜噜相机」并授权相机。轻点画面中的人，选择背斜挎包的 **噜噜 A** 或戴荷叶边帽的 **噜噜 B**。选择「真人」撤销替换。最多同时识别三人，可逐个设置。
3. 点快门后切换「原图」和「噜噜图」查看效果。勾选 **同时保存噜噜图和原图**，点 **保存两张**。第一次使用默认不勾选，之后记住你的设置。没有替换人物时只显示「保存原图」。
4. 在系统相册的 `Pictures/LuLuCamera` 中查看文件。同一组 PNG 共用文件名前缀，`_original` 是同帧原图，`_lulu` 是离线合成图。若配置了高清服务，选中高清图时双存的是 `_hd` 与原图。切到原图比较不会改变已选的替换版本。

「原图」保留拍照画面的方向、前置镜像和裁剪，分辨率以拍后页为准。相机优先请求 1280 × 720 的分析帧，实际像素数由镜头和取景范围决定。

## 半身与动作

- 靠近镜头时，噜噜会随人物从全身切换到腰部、胸部和头肩构图。半身自拍会让脚自然留在画面下方。举起手不会把手尖当成头顶。
- 两款角色的头、躯干、双臂和双腿分层绘制，可跟随歪头、侧倾、抬手和迈步。短手短脚的活动有范围限制，手指、表情和大幅转身没有单独建模。
- 取景使用 Android 硬件加速画布。人体识别和背景修补仍在本机 CPU 上处理。拍照时冻结同帧姿态和背景，在后台绘制 PNG。不同绘制设备的抗锯齿可能略有不同。
- 原人物露在角色外的区域采用附近的背景补色和纹理。复杂图案、多人重叠、快速挥手时仍可能出现接缝。人物暂时失跟时会暂停替换。

## 构建和验收

项目使用现有 GitHub Actions。后端测试、角色检查、模型校验、Android lint 和 JVM 测试通过后构建 APK，再校验签名、包内角色及模型。安装包上传后，CI 还会在 Android 15 模拟器安装启动，验证全身、腰部、近景和挥手照片，并对照硬件预览和导出结果，复测重启恢复与 MediaStore 双存回读。发布仍以用户在目标手机上的人工验收为准。

高清服务为可选项。手动运行 CI 时可填写 `api_base_url`，也可以设置仓库变量 `LULU_API_BASE_URL`。留空时默认隐藏入口。只有用户明确同意后才上传照片。配置见 [服务说明](docs/ready-to-use.md)、[后端](backend/README.md)、[接口](docs/generation-api.md) 和 [隐私](docs/privacy.md)。

内测 APK 使用 `.debug` 包名和 CI 调试签名。正式签名从 `LULU_RELEASE_STORE_FILE`、`LULU_RELEASE_STORE_PASSWORD`、`LULU_RELEASE_KEY_ALIAS`、`LULU_RELEASE_KEY_PASSWORD` 读取，签名材料不入库。

## 目录约定

- `android/` 放客户端、Gradle 配置和测试，`backend/` 放高清服务和后端测试，`scripts/` 放校验脚本。
- `assets/characters/` 只将 `lulu_a.png`、`lulu_b.png` 两张运行素材同步到 `android/app/build/generated/luluAssets/characters/`，由 clean 清除。参考截图留在本地。
- `android/app/src/main/res/drawable/` 存放启动图标等界面矢量资源，使用小写下划线命名，替换时清除无引用文件。
- `android/app/src/androidTest/java/com/lulucamera/app/camera/` 存放需要 Android 的相机与相册测试，使用 `*Test.kt` 命名。测试只清理自身创建的临时图片和记录。
- 本地轻量验证的临时类和输出放在 `tmp/`，按验证用途命名，验证完成后清理。安装包只保留在 CI artifact 或本地忽略的 `dist/`，不提交构建产物。
- `docs/` 存放[架构](docs/architecture.md)、[验证记录](docs/verification-status.md)和[依赖记录](docs/third-party.md)。[原始计划](PLAN.md)保留历史设计和验收目标。[项目规范](AGENTS.md)约束开发和 Git 操作。
