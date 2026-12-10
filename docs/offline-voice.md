# ChenIME 离线语音输入

使用 sherpa-onnx 官方 Android 2.0.4 SDK 和 X-ASR INT8 带标点流式模型，不使用其他输入法源码。160 / 480 / 960 ms 是模型分块大小，不是承诺的首字延迟。默认均衡 480 ms，各档独立下载，压缩包各约 134 MB。未安装的档位可以在设置里下载，也可导入同一官方压缩包。下载和导入都校验固定版本、长度及 SHA-256。

点击键盘麦克风开始，再点一次结束；长按开始、松开结束，长按期间滑离取消。模型输出的部分结果实时替换输入框的暂存内容，结束后才提交。标点由模型给出；本地规则处理常见中文数字和百分数，Android ICU 或已有的 OpenCC 转简体。密码等敏感输入框不能录音。PCM 仅留在内存；不保存录音、不上传录音或文本、不调用系统或云端识别器。模型下载是唯一新增联网行为；模型和热词设置不进系统云备份。

## APK 及签名

基础 APK 只带 SDK 的 JVM 接口。SDK 的 ABI 专用原生库放在同包名、同版本、同签名的可选 split APK 中，不占基础 APK 体积，不是另一个应用。发布构建会产出两个未签名 APK。用同一证书签名两个文件，再一起安装；升级时同样要更新这两个文件。只安装基础 APK 不会加载语音原生库。

    ./gradlew :app:fetchVoiceSdk :app:assembleDebug
    python3 tools/build_voice_split.py --base "$BASE_APK" \
      --aar app/build/voice-sdk/sherpa-onnx-static-link-onnxruntime-2.0.4.aar \
      --abi arm64-v8a --build-tools "$ANDROID_HOME/build-tools/37.0.0" \
      --android-jar "$ANDROID_HOME/platforms/android-37.0/android.jar" \
      --out voice-unsigned.apk
    adb install-multiple -r "$SIGNED_BASE_APK" "$SIGNED_VOICE_SPLIT"

## 许可与来源

- [sherpa-onnx Android SDK](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) / [源代码](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.4)：Apache-2.0。
- [X-ASR 模型卡](https://huggingface.co/GilgameshWind/X-ASR-zh-en) / [Sherpa 官方部署文件](https://k2-fsa.github.io/sherpa/onnx/x-asr/)：Apache-2.0。
- [ONNX Runtime](https://github.com/microsoft/onnxruntime)：MIT；Android SDK 原生库内含 Runtime，[第三方声明](https://github.com/microsoft/onnxruntime/blob/main/ThirdPartyNotices.txt)。
- [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)：Apache-2.0。Android 10 及以上使用系统 ICU；更旧版本沿用应用已有的 OpenCC。

三档模型的 bpe.model SHA-256 均为 f87a38025a5fdd1e4e9591f6a44bb81295097ce0b80df6f4ab9f44e52c64ca5f。使用官方 scripts/export_bpe_vocab.py 从该文件生成随应用分发的 bpe.vocab，供 SDK 本地编码热词。

## 验收

用 Android 14 及以上真机在飞行模式验证三档，分别测首字延迟、最终结果、标点和热词。覆盖权限拒绝、点击与长按、静音自动结束、滑动取消、切走输入框或键盘、普通键盘与密码框、后台回收、无模型、导入错档、删除模型和大小对比。用 120 Hz 设备分别测有无语音时的键盘帧率；模型文件下载不应触发录音或把麦克风数据写盘。
