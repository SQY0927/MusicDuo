# 本地音频 EQ（Android）

从网页原型迁移的 Android 原生本地音频 EQ。界面使用 Kotlin + Jetpack Compose，实时音频核心使用 C++ + Oboe，不使用 WebView，也不上传音频。

## 已实现功能

- 本地音频导入、持久播放列表、顺序/循环/随机播放、进度跳转、音量调节
- 原生实时波形与 64 段对数频谱显示
- 20 Hz–20 kHz 共 31 段 peaking EQ，0.5 dB 步进，标准/柔和两种 Q 值
- 低音、动态低音、温暖、人声、临场、清晰、高音、动态压缩、氛围、环绕、混响、展宽、谐波激励、电子管饱和、去齿音、响度最大化、输出增益、声道平衡
- 动态 EQ 开关、阈值/比率、声道模式、独立左右增益
- 内置预设、自定义预设、预设/设置 JSON 导入导出
- WAV PCM16、PCM24、IEEE float32 导出，44.1/48/96/192 kHz 重采样及效果尾音
- 前台播放服务与媒体音频焦点

## 构建

要求：JDK 17、Android SDK 35、NDK 27、CMake 3.22.1。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

GitHub Actions 已配置自动单元测试、编译和 APK Artifact 上传。由于当前环境约定不在本机执行编译，代码完成时仅做静态一致性检查；首次 CI 结果才是实际编译验证。

## 结构

- `app/src/main/java/com/eq/audio/ui/`：Compose 界面
- `app/src/main/java/com/eq/audio/AppViewModel.kt`：播放、导入导出、持久化状态
- `app/src/main/java/com/eq/audio/audio/`：MediaCodec 解码、JNI 引擎封装、WAV 编码、前台服务
- `app/src/main/cpp/nativeeq.cpp`：RBJ 滤波器、动态处理、混响、饱和及实时渲染
- `app/src/main/java/com/eq/audio/data/`：设置、预设与播放列表模型

## 与网页版的差异

为修正网页版名不副实和错误连接，Android 版按实际信号含义实现：

- “动态 EQ”仍是全频动态压缩，不冒充分频段动态 EQ。
- “柔和模式”通过降低 Q、提高 EQ 增益实现，不是线性相位。
- “立体声展宽”保留原型的统一增益行为，不宣称为中侧处理。
- “氛围”保留湿声增益行为；混响改为低内存反馈延迟网络，不加载随机长 IR。
- EQ 关闭时旁路 EQ 与前置效果，实时播放和离线导出一致。
- 重采样使用线性插值，优先控制内存和耗时；这不是高质量多相重采样。

完整复刻指功能与可调参数覆盖，而非逐采样复制浏览器的 Web Audio 实现。压缩包络、混响和重采样的具体听感会与浏览器版本存在差异。

当前采用整曲解码到内存后播放和导出，长音频会占用较多内存；后续若支持超大文件，需要改为流式解码与分段渲染。
