# STM32 Camera V7 — USB + 经典蓝牙串口透传
适用原 V6 工程（STM32F103ZET6 正点原子精英板 / ST7789 240×320）。
保留 V6 USB 120×160 RGB565、触摸画板、校准及旋转。新增经典蓝牙 SPP（HC-05/HC-06 兼容透传模块）；不是 BLE GATT，不支持所有外观相似的模块。

## 1. 接线
断电后使用杜邦线。依据照片：模块背面为 Power 3.6–6V、LEVEL 3.3V。
| 模块 | 开发板 |
|---|---|
| VCC | 标有 5V 的电源输出 |
| GND | GND |
| RXD | PB10 (USART3_TX) |
| TXD | PB11 (USART3_RX) |
| EN | 暂不接，普通透传模式 |
| STATE | 不接 |
电源与信号电平不同，不把 5V 接到 RXD/TXD。不要直接把六针模块插进 ATK MODULE 插座；引脚排列未必相同。用开发板原配 DC 电源，手机不用 USB 线。若无法配对，确认模块并非 AT 模式，且处于从机/可连接模式。

## 2. 烧录
打开 STM32/Projects/MDK-ARM/atk_f103.uvprojx，重新编译 (Rebuild)，烧录，复位。界面显示 USB V7 和 BT:9600。右上角 BT 数字区域轻触一次切换 STM32 UART 波特率：9600→38400→115200→57600→230400→9600。切换不改变模块内部波特率，不写 AT 参数；每次复位回到 9600。
若触摸不准，先完成 CAL 校准。USB/CAN 跳帽不必因为蓝牙修改。不要同时用 USB 相机和蓝牙传图。

## 3. 编译 APK
将 Android 文件夹中的文件更新到原 GitHub 仓库同名路径，保留已有可用的 .github/workflows/build-apk.yml。Actions 手动运行，绿色成功后在该运行详情的 Artifacts 下载并解压 APK。新建仓库时，也可使用本包 .github/workflows/build-apk.yml（隐藏目录需显式上传）。仓库根目录必须能看到 Android/app 和 Android/settings.gradle。
V7 的 applicationId 为 com.example.stm32camera.v7，不覆盖以前的 APK；调试版已由 Gradle 在云端编译后签名。当前包不包含 APK 或经过 Keil 目标链接的 HEX。

## 4. 使用
1. 在 Android 系统蓝牙设置中配对模块，常见名称 HC-05、HC-06；常见 PIN 1234 或 0000（以模块为准）。
2. 打开 STM32 Camera V7，点击连接蓝牙，授予附近设备权限，选择该已配对模块。成功条件为 STM32 回应握手。
3. 如果应答超时，退出手机 App 连接流程并轻触开发板 BT 波特率区域切换，再尝试连接。先检查 9600、38400、115200。若始终失败，用串口工具查明实际模块型号、模式和波特率。
4. 点击发送彩条；成功则验证手机→蓝牙→UART→LCD。点击停止传输返回画板，再点击开始摄像头。
5. 停止后可切换 30×40 或 60×80。低分辨率是保带宽策略，实际画质和帧率比 USB 低。停止后仍可重新启动或发送彩条。
6. USB 方式仍可用；选连接 USB，使用已有 OTG 接法。
## 5. 协议及速率
手机缩放 RGB565 图像为 30×40 或 60×80 RGB332（256 色）；仅当 RLE 更小才启用。每帧 BTV1 16 字节头（type/w/h/encoding，len 和 seq 为 LE32）、payload、CRC32(payload) LE32。PING=1、FRAME=2、STOP=3。STM32 校验帧并刷屏再发 BAK + 状态字节 + LE32 seq。逐帧等待应答，避免堆积旧帧。
9600 baud 8N1 的理想 UART 字节率 960B/s，30×40 原始帧约 0.8 fps、60×80 约 0.2 fps；115200 baud 为 11520B/s，30×40 受 APP 5fps 上限限制，60×80 理想约 2.4fps。实际低于理论，RLE 可能提升简单画面速度；高速串口需要模块本身支持相同设定。不是实机性能承诺。
## 6. 验证范围
已在宿主机进行新增 C 模块语法检查、Java 编解码测试、Java 生成数据包→C 解析的交叉验证、CRC 损坏拒绝验证。未在实际蓝牙模块、Keil ARM 链接环境或手机上执行 V7；请先做彩条和握手测试。
