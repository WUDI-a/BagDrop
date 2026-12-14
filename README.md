# BagDrop · 电脑 ⇄ 手机，一条热点直连

手机开热点 → 电脑连上，两个方向都能传，不碰数据线、不上传云端：

- **电脑 → 手机**：把图片 / 视频拖进桌面悬浮窗，直接进手机相册
- **手机 → 电脑**：手机里选文件发过去，图片进 `D:\System\Video\Terraria`，视频 / 音频进 `D:\System\Video`

![悬浮窗预览](docs/preview.png)

---

## 特性

- **电脑端**：无边框置顶悬浮窗，拖拽即发，托盘常驻后台；`Ctrl+V` 直接发剪贴板截图
- **手机端**：单页深色界面，「接收 / 发送 / 后台常开」三块卡片，支持多选文件
- **零配置配对**：两边都用 UDP 广播自动发现（手机在热点里是网关，电脑是 DHCP 客户端、IP 会变，所以靠广播互报地址）
- **不依赖重型框架**：电脑端 WPF + .NET 8；手机端原生 Android，无 AndroidX、无 Gradle
- **相册直写**：Android 10+ 走 MediaStore `RELATIVE_PATH` + `IS_PENDING`，落地立刻可见，不需要存储权限
- **双向独立**：哪边发都行，互不影响

---

## 目录结构

```
.
├── dist/                    预编译产物（自签，说明见下）
│   ├── BagDrop.exe          电脑端单文件，双击即用
│   └── BagDrop.apk          手机端 v1.1
├── PC/BagDrop.Desktop/      电脑端源码（WPF / net8.0-windows）
│   ├── MainWindow.xaml(.cs) 悬浮窗 + 拖放 + 发送队列
│   ├── TrayHost.cs          托盘菜单 / 开机自启 / 防火墙
│   ├── Core/InboxServer.cs  手机 → 电脑收件口（TCP 8850）
│   ├── Core/InboxBeacon.cs  应答手机查找（UDP 8851）
│   ├── Core/PhoneLocator.cs 找手机（UDP 8849 + 网关探测）
│   └── Core/Uploader.cs     电脑 → 手机上传
├── Android/app/             手机端源码
│   └── src/com/bagdrop/     SinkService / HttpSink / MediaSaver / PcClient …
├── Android/build-apk.sh     不用 Gradle 的打包脚本（aapt2 + javac + d8 + apksigner）
├── tools/                   图标生成脚本、协议联调用的模拟服务
└── docs/preview.png
```

> `BagDrop.exe` 是 framework-dependent 单文件，需要 [.NET 8 Desktop Runtime](https://dotnet.microsoft.com/download/dotnet/8.0)。
> 不想装运行时就自己 `dotnet publish --self-contained`。

---

## 一、装好、连上

**1. 手机装 APP**

把 `dist/BagDrop.apk` 传到手机，点开安装。提示「未知来源应用」允许即可 —— APK 是自签名的，不走应用商店。

打开后是三块卡片：接收开关 / 电脑状态 / 后台常开。

**2. 手机开热点，电脑连上**

手机：设置 → 个人热点 → 打开。
电脑：点右下角 WiFi，连这个热点。

> 同一个 WiFi 路由器也行，不要求是热点，只要两台设备在同一局域网。

**3. 电脑双击 `dist/BagDrop.exe`**

屏幕右下角出现深色悬浮窗，圆点变绿、显示手机型号就通了。

> ⚠️ **第一次运行 Windows 会弹防火墙对话框**（因为要接手机传来的文件），点「允许访问」。
> 当时点了取消的话，右键托盘图标 →「允许手机连电脑（防火墙）」，走一次管理员授权即可。

---

## 二、两个方向

### 电脑 → 手机

| 操作 | 效果 |
| --- | --- |
| 拖入图片 / 视频 | 直接发送，多个排队 |
| `Ctrl + V` | 发剪贴板里的图（截图很方便） |
| 点 `✕` / 双击标题栏 | 收进托盘，后台继续收 |
| 拖标题栏 | 挪窗口位置（会记住） |
| 鼠标悬停 | 看手机型号、IP、收件口和收件目录 |

落在手机 `相册/Pictures/BagDrop`，视频在 `Movies/BagDrop`。

### 手机 → 电脑

APP 里「电脑」卡片：

- **选图片** → `D:\System\Video\Terraria`
- **选视频·音频** → `D:\System\Video`

两个按钮都支持多选，实时显示 `发送 1/3：xxx 45%`。收件目录可在 `bagdrop.config.json` 里改（`InboxImageDir` / `InboxMediaDir`）。

---

## 三、手机端「后台常开」（可选）

打开后：开机自启 + 每 15 分钟看门狗 + 申请加入电池优化白名单。

> 老实说：Android 12 起禁止后台直接拉前台服务，真被系统清掉时大概率拉不起来。这种情况会弹一条
> 「BagDrop 接收被系统停了，点这里恢复」的通知，点一下就好。
> 国产 ROM（MIUI / EMUI / ColorOS…）还需在系统设置里允许**自启动**与**后台运行 / 不限制电量**。

---

## 四、端口 / 协议

| 端口 | 方向 | 谁在听 | 干嘛 |
| --- | --- | --- | --- |
| 8848 | 电脑 → 手机 | 手机 | 收文件，写相册 |
| 8849 | 发现 | 手机 | UDP 应答电脑广播 |
| 8850 | 手机 → 电脑 | 电脑 | 收文件，写 `D:\System\Video`（图片进 `\Terraria`） |
| 8851 | 发现 | 电脑 | UDP 应答手机广播 |

两边都是极简 HTTP：`POST /upload?name=xxx&kind=image|video|audio`，body 为文件原始字节，带 `Content-Length`（不用 multipart / chunked）；`GET /ping` 返回 JSON 用于探活。

发现协议：`BAGDROP_DISCOVER_V1` / `BAGDROP_HERE_V1 <port> <model>`（电脑找手机）、`BAGDROP_FIND_PC_V1` / `BAGDROP_PC_HERE_V1 <port> <name>`（手机找电脑）。

电脑端收件用自己写的 `TcpListener` 而不是 `HttpListener` —— 后者需要管理员权限或 urlacl，普通双击跑不起来。

### 命令行

```bat
BagDrop.exe --probe                                    找手机
BagDrop.exe --send "D:\a.jpg" "D:\b.mp4" [--host IP]     发到手机
BagDrop.exe --serve [--img-dir X] [--media-dir Y]        只开收件口，调协议用
BagDrop.exe --shot out.png                              把悬浮窗渲染成 PNG
```

结果同时写 `bagdrop-cli.log`。退出码：0 成功、2 没找到手机、3 部分失败、5 端口被占。

---

## 五、常见问题

**手机发不到电脑**

1. 防火墙 —— 最常见，见上面第三步的 ⚠️。
2. 电脑端得开着（托盘有图标）；退出程序就没人收件了。
3. 手机显示「电脑：没找到」→ 点「重找」；确认两边真在同一热点 / WiFi。
4. 电脑多个网卡时广播可能走错网卡，断开重连热点再试。

**电脑发不到手机**

1. 看手机 APP 第一张卡片开关是不是绿的。
2. 悬浮窗圆点红色 = 没连上，点托盘「重新连接手机」。
3. 少数路由器拦 UDP 广播，托盘 →「指定手机 IP」填 APP 上显示的地址（通常 `192.168.43.1`）。

**其它**

- 端口被占：手机端提示 8848 起不来；电脑端提示 8850 起不来（改 `bagdrop.config.json` 的 `InboxPort`）。
- `D:\System\Video` 没权限：首次收件会自动建目录，被安全软件拦就手动建个空的。
- 电脑 → 手机只收图片 / 视频；音频只在手机 → 电脑方向支持。

---

## 六、从源码构建

**电脑端**（.NET 8 SDK）：

```bat
cd PC\BagDrop.Desktop
dotnet build -c Release
dotnet publish -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o ..\..\dist
```

**手机端**（不需要 Gradle，只要 Android SDK + JDK 17 + Python 3）：

```bash
cd Android
# 1) 用 sdkmanager 装 platforms;android-34 与 build-tools;34.0.0
# 2) 签名口令：写入 keystore/pass.txt（一行），或 export BAGDROP_KS_PASS=xxx
# 3) 打包
bash build-apk.sh
```

脚本支持环境变量覆盖默认路径：`ANDROID_SDK`、`JAVA_HOME`、`PYTHON`。
首次运行若没有 `keystore/bagdrop.jks`，脚本会用该口令自动生成一个。

常调的位置：

- 端口：`Android/app/src/com/bagdrop/HttpSink.java` 的 `PORT`、`PC/.../Core/AppConfig.cs` 的 `Port` / `InboxPort`
- 手机端相册子目录：`MediaSaver.java` 里的 `"BagDrop"`
- 电脑端收件目录：`bagdrop.config.json`
- 支持的类型：`PC/.../Core/Models.cs` 的 `ImageExt` / `VideoExt` / `AudioExt`
- 悬浮窗尺寸配色：`MainWindow.xaml` + `MainWindow.xaml.cs` 顶部刷子
- 手机 UI：`MainActivity.java` 的 `buildUi()` 与文件顶部颜色常量

---

## 七、仓库里**不含**什么

为避免泄露个人信息、也避免仓库变大，以下内容由 `.gitignore` 排除：

| 排除项 | 原因 |
| --- | --- |
| `Android/keystore/`（.jks + pass.txt） | 应用签名私钥与口令，绝不公开 |
| `bagdrop.config.json` | 本机 IP、窗口位置等运行时状态 |
| `*.log` | 命令行日志 |
| `bin/` `obj/` `Android/build/` | 构建中间产物 |
| `.build/` | Android 工具链（约 420MB） |
| `.workbuddy/` | 本地工作记录 |

因此：**自己重新打包出来的 APK 签名与 `dist/` 里那个不同，两者不能互相覆盖安装**。要续用同一签名，请自行保管 `Android/keystore/`。

## License

未附带开源协议。要拿去用请自行加一个（MIT / Apache-2.0 都行）。
