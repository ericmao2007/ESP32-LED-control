# ESP32 LED Control

Control 15 LEDs on an ESP32 from an Android phone over Bluetooth Low Energy (BLE). The firmware was built and flashed to an ESP32-D0WD-V3. The board advertises as **ESP32-LED-BLE**.

## Using the Android app

1. Transfer `dist/ESP32-LED.apk` to an Android phone running Android 8.0 or later and install it. The APK uses a development signature. If prompted, allow your file manager to install it.
2. Keep the ESP32 powered over USB and turn on Bluetooth on your phone. System-level pairing is unnecessary.
3. Open **ESP32 LED Control**, grant **Nearby devices** permission on Android 12 or later, tap **Scan**, and select `ESP32-LED-BLE`. On Android 8–11, grant location permission and turn on location services to scan.
4. Tap a GPIO button to toggle its LED. You can turn on multiple LEDs at once. Tap **All off** to turn them all off.

The app scans for the BLE service UUID in the foreground and stops after 10 seconds. On Android 12 and later, the app needs neither location permission nor Wi-Fi or internet access. The app queries the LED state every 3 seconds and disconnects when you leave it. The firmware turns off all LEDs on disconnect or after 15 seconds without a command if the connection has stalled.

The displayed state reflects the firmware's GPIO output state. Phone scanning, the on-device interface, and end-to-end BLE control still need verification on an Android phone.

## Wiring

For each LED, connect the GPIO pin through a **470 Ω resistor** to the LED anode (long lead), then connect the LED cathode (short lead) to GND. Use one resistor per LED.

Supported GPIO pins, in bit order:

`23, 22, 21, 19, 18, 17, 16, 4, 32, 33, 25, 26, 27, 14, 13`

HIGH turns the LED on and LOW turns it off. All LEDs start off. The firmware leaves boot strapping pins, serial TX/RX pins, input-only pins, and flash pins unused.

## Firmware development

The PlatformIO environment is `nodemcu-32s`. It uses Arduino ESP32 core 2.0.17 and pins the Espressif32 platform to 6.12.0.

```sh
~/.platformio/penv/bin/pio run
~/.platformio/penv/bin/pio run -t upload
~/.platformio/penv/bin/pio device monitor -b 115200
```

Set `upload_port` in `platformio.ini` to match your board's serial port. The current value is `/dev/cu.usbserial-0001`.

USB serial uses newline-delimited ASCII. Each BLE GATT write carries one complete ASCII command of up to 20 bytes with an optional newline. The firmware returns status via notification.

- `GET` reads the current state.
- `SET 23 1` turns on the LED on GPIO 23.
- `SET 23 0` turns off the LED on GPIO 23.
- `ALL 0` turns off all LEDs.
- Successful commands return `STATE <decimal bitmask>` in the GPIO bit order shown above.
- Invalid commands return `ERR invalid_command`.

Run the serial device test to toggle each channel briefly and turn them all off afterward.

```sh
~/.platformio/penv/bin/python scripts/verify_device.py
```

Previous verification covered the flashed data hash, SET/GET/OFF on all 15 channels, rejection of invalid pins and parameters, split commands, and CRLF line endings. The test exercises the shared command handler over serial. Phone BLE transport and actual light output require separate verification.

## BLE GATT

| Item | Value |
| --- | --- |
| Device name | `ESP32-LED-BLE` |
| Service | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` |
| RX (write with response) | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` |
| TX (read and notify) | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` |

After connecting, the app discovers the service, writes the TX Client Characteristic Configuration Descriptor (CCCD) to subscribe to notifications, and sends `GET` to synchronize state. The app allows one GATT write at a time and waits up to 2.5 seconds for both the write callback and the firmware status notification. On disconnect, the firmware turns off all LEDs and resumes advertising.

## Building the Android app

The entry point is `android-app/src/com/eric/leds/MainActivity.java`. The app has no third-party Android library dependencies. Building requires a JDK, Android SDK Platform 35, and Build Tools 35.0.0. The build script defaults to the local SDK in `.tools/android-sdk`.

```sh
# Set JAVA_HOME to your JDK and put java, javac, jar, and keytool on PATH.
# Set ANDROID_SDK_ROOT if your SDK is installed outside .tools/android-sdk.
./android-app/build.sh
```

The build produces `dist/ESP32-LED.apk` (version 2.1-BLE). The APK's v2 and v3 signatures were verified with `apksigner`. The development signing key at `android-app/debug.keystore` is for local installs. Keep the same key to install updates over an existing copy.

[Android Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions) · [Espressif Arduino libraries](https://docs.espressif.com/projects/arduino-esp32/en/latest/libraries.html)
