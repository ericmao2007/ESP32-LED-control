# ESP32 BLE 灯控

已为 USB 设备 `20:50:0D:4F:02:1C`（ESP32-D0WD-V3）编译并烧录固件。蓝牙名称：**ESP32-LED-BLE**。

## 手机使用

1. 把 `dist/ESP32-LED.apk` 传到 Android 手机安装（Android 8.0 及以上）。这是本地开发签名 APK，系统询问时允许当前文件管理器安装。
2. ESP32 保持 USB 供电，打开手机蓝牙；BLE 无需先到系统设置配对。
3. 打开「ESP32 灯控」，允许「附近的设备」权限（Android 12 及以上），点击「扫描设备」，选择 `ESP32-LED-BLE`。Android 8–11 还需要定位权限及开启系统定位才能扫描。
4. 点击 GPIO 按钮切换对应灯，再点一次熄灭；可以同时开启多个灯。「全部熄灭」关闭所有灯。

App 在前台按 BLE 服务 UUID 扫描设备，扫描 10 秒后停止。Android 12 及以上不需要定位权限，也不需要 Wi-Fi 或互联网。离开 App 会断开连接；固件检测蓝牙断开后关灯。如果无线链路异常但尚未报告断开，15 秒没有收到指令也会关灯。手机 App 每 3 秒查询状态。

状态表示固件记录的 GPIO 输出状态，没有光学传感器确认 LED 是否实际发光。手机 BLE 扫描、实际界面显示和端到端控制尚需在手机上验证，当前没有连接可调试 Android 手机。

## 接线

每路：GPIO → **470Ω 电阻** → LED 正极（长脚）→ LED 负极（短脚）→ GND。每颗 LED 都需要独立电阻。

图中全部 15 个绿色 GPIO：

`23, 22, 21, 19, 18, 17, 16, 4, 32, 33, 25, 26, 27, 14, 13`

HIGH 亮，LOW 灭；上电默认全部熄灭。没有使用图中的橙色启动引脚、串口 TX/RX、只读引脚或闪存引脚。

## 固件开发

PlatformIO 环境为 `nodemcu-32s`，Arduino ESP32 core 2.0.17，Espressif32 平台固定为 6.12.0。

```sh
~/.platformio/penv/bin/pio run
~/.platformio/penv/bin/pio run -t upload
~/.platformio/penv/bin/pio device monitor -b 115200
```

`platformio.ini` 的串口为当前设备 `/dev/cu.usbserial-0001`，更换电脑时修改 `upload_port`。

USB 串口使用 ASCII 换行协议。BLE 每次 GATT Write 携带一条完整 ASCII 指令（最多 20 字节，可以省略换行），通过 Notify 返回状态：

- `GET`：读取状态。
- `SET 23 1`：打开 GPIO23。
- `SET 23 0`：关闭 GPIO23。
- `ALL 0`：全部关闭。
- 成功回复 `STATE <十进制掩码>`；位顺序与上面 GPIO 列表一致。
- 无效指令回复 `ERR invalid_command`。

设备测试（逐个短暂开灯，最后全部关闭）：

```sh
~/.platformio/penv/bin/python scripts/verify_device.py
```

已验证：烧录数据哈希、15 路逐个 SET/GET/OFF、无效引脚与参数拒绝、分段指令及 CRLF。此测试通过串口执行同一套指令处理逻辑，未验证手机 BLE 传输和实际光输出。

## BLE GATT

- 设备名：`ESP32-LED-BLE`
- Service：`6e400001-b5a3-f393-e0a9-e50e24dcca9e`
- RX（Write with response）：`6e400002-b5a3-f393-e0a9-e50e24dcca9e`
- TX（Read / Notify）：`6e400003-b5a3-f393-e0a9-e50e24dcca9e`

App 连接后发现服务，写入 TX 的 CCCD 订阅通知，再发送 GET 同步状态。每次只允许一个 GATT 写操作，指令须在 2.5 秒内收到写入完成回调及固件状态回复。通知和 GATT 写入完成都确认后才允许下一次操作。BLE 断线自动关灯并重新广播。

## Android 构建

源码：`android-app/src/com/eric/leds/MainActivity.java`。

不依赖第三方 Android 库。构建需要 JDK、Android SDK Platform 35、Build Tools 35.0.0；本次 SDK 装在项目 `.tools/android-sdk`，不会提交到版本管理。

```sh
# 设置 JAVA_HOME 到本机 JDK，并确保 java/javac/jar/keytool 在 PATH 中。
# 如果 SDK 不在 .tools/android-sdk，设置 ANDROID_SDK_ROOT。
./android-app/build.sh
```

构建输出 `dist/ESP32-LED.apk`（版本 2.1-BLE，英文界面，可覆盖安装原版本）。开发签名密钥为 `android-app/debug.keystore`，仅用于本地安装，不用于应用商店发布；更新安装需保留同一签名密钥。APK 已通过 apksigner 的 v2/v3 签名校验。

蓝牙权限参考：[Android 官方文档](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)。ESP32 型号蓝牙支持参考：[Espressif 官方库文档](https://docs.espressif.com/projects/arduino-esp32/en/latest/libraries.html)。
