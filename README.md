# 象棋

## 功能特性

- **单人对弈**：可选执红先手或执黑后手。电脑从评分接近的合法招法中加权随机选招，休闲难度，可离线玩。人机悔棋立即回到你上次走棋前。
- **落子反馈**：棋子移动和吃子带动画，落子、吃子、将军、结束有不同的音效。音效开关会记住上次选择，对局中退出会要求确认。

1. **局域网直连对弈**：
   - 一人点击「创建房间（作为主机）」，另一人在同一 Wi-Fi 或手机热点下自动发现房间并点击加入（同时支持手动输入主机 IPv4 地址连接）。
   - 全程不依赖外网服务器。
2. **自由选择红黑方**：
   - 开局前房间大厅内，房主或客机均可自由点击选择红方（先手）/ 黑方（后手）或互换阵营，实时同步，红方在己方视角下方、黑方自动翻转棋盘使己方在下方。
3. **合法落子提示**：
   - 选中己方棋子时，棋盘以绿点标注所有合法空位、以绿圈标注可吃敌子位置；自动过滤送将与“将帅照面（飞将）”等非法走法。
4. **将军 / 将死 / 困毙检查**：
   - 每次落子后自动检测是否“将军”，并以红圈高亮受威胁的帅/将及文字提示；无任何合法走法时自动判定“将死”或“困毙”并宣布胜负。
5. **不限步时局时**：
   - 无单步倒计时与全局计时器，可从容思考。
6. **悔棋（需对方同意）**：
   - 对局中点击「悔棋」，向对方发送请求；对方点「同意」后双方棋盘同步回到你上一步走之前（若对方已应着则一并撤回，共 2 步），点「拒绝」则不变。
   - 等待答复期间不能落子；认输结束的对局不能悔棋，将死后可悔棋继续。
7. **卸载零残留设计**：
   - **零存储权限**：`AndroidManifest.xml` 中不申请任何文件/存储权限（`READ/WRITE/MANAGE_EXTERNAL_STORAGE`）。
   - **应用私有数据**：对局和房间状态存放于内存，音效开关保存在应用私有目录，正常卸载时由系统删除。应用不向共享存储写文件。
   - **禁止系统备份残留**：已配置 `android:allowBackup="false"`、`android:fullBackupContent="false"` 及 `data_extraction_rules.xml` 全量排除规则，应用不会创建备份或共享存储文件。通过浏览器手动下载的 APK 属于下载文件，可单独从下载目录删除。

## 如何获取 APK
每次推送到 main 分支，GitHub Actions 会自动编译。到仓库的 **Actions** 页面，打开最新一次 “Build Android APK” 运行，在页面底部 Artifacts 下载 `Xiangqi-APK`，解压得到 `Xiangqi.apk`，分别安装到两台手机。

## 联机方法
两台手机连同一个 Wi-Fi（或一台开热点另一台连上）。一人点「创建房间（作为主机）」，另一人打开 App 后会自动搜索，房间出现在列表里点一下就进。

自动搜索同时用三种方式：接收主机 UDP 广播、主动发 UDP 搜索请求、扫描本网段 /24 的 TCP 探测端口（18890），所以路由器屏蔽广播时也能找到。只有开启了“AP 隔离/访客网络”的 Wi-Fi 两台设备互相不通，这种情况请改用手机热点。实在找不到可点「找不到房间？手动输入 IP」。

---

# 地图定位（MockMap，`mockloc` 模块）

一个只做虚拟定位的小工具：地图点选、地名搜索、官方 Mock Location 注入，安装/卸载零残留。包名 `io.manatsu.mockmap`，支持 Android 7.0（API 24）到 Android 14（API 34）。

## 功能

- **地图选点**：OpenStreetMap 底图，点按或长按地图任意位置落针，坐标实时显示到小数点后 5 位。
- **地点搜索**：输入地名（如「上海外滩」）走 Nominatim 搜索，或直接输入 `31.2304,121.4737` 跳转。
- **官方 Mock Location**：通过系统 `LocationManager.addTestProvider / setTestProviderLocation` 同时向 GPS 与 NETWORK 两个 provider 每秒注入一次坐标，不使用 Xposed、不 hook 系统。
- **出现在系统选择器里**：manifest 声明了 `android.permission.ACCESS_MOCK_LOCATION`（development 级权限），所以「开发者选项 → 选择模拟位置信息应用」列表里能看到「地图定位」并直接选中；不想手动点选也可以走 ADB appops。
- **默认位置**：湖北省妇幼保健院街道口院区（武汉市洪山区武珞路745号，30.530500, 114.346824），首次打开即定位到这里。
- **前台服务**：注入期间常驻通知，可一键停止；停止时关闭并移除测试 provider。
- **ADB 免点选授权**：应用内「ADB 授权」会显示并复制需要执行的命令，不需要在开发者选项里手动找应用。
- **自动化入口**：`adb shell am start -n io.manatsu.mockmap/.MainActivity --ed lat 31.2304 --ed lon 121.4737 --ez start true`，停止用 `--ez stop true`，方便脚本/Tasker 调用（`--es` 传字符串也兼容）。

## 使用步骤

1. 安装 APK，打开应用；首次点「开始模拟」时授予定位权限。
2. 手机连电脑，开启开发者选项和 USB 调试，执行（应用内「ADB 授权 → 复制命令」可直接复制）：

   ```bash
   adb shell appops set io.manatsu.mockmap android:mock_location allow
   adb shell pm grant io.manatsu.mockmap android.permission.ACCESS_FINE_LOCATION
   ```

   或者在「开发者选项 → 选择模拟位置信息应用」里选择「地图定位」。
3. 回到应用，点「开始模拟」。状态栏出现常驻通知即表示正在注入。

## 卸载零残留

- 不申请任何存储权限，`AndroidManifest.xml` 里显式移除了 `READ/WRITE_EXTERNAL_STORAGE`。
- 地图瓦片缓存被 `MockMapApp` 固定到 `/data/data/io.manatsu.mockmap/files/osmdroid`，只写应用私有目录；不创建 `/sdcard/osmdroid`、`Android/data`、`Android/media` 等外部目录。
- `allowBackup=false`，`data_extraction_rules.xml` 全量排除云备份和换机迁移，不会在云端或新机留下数据。
- 退出/停止时关闭并移除测试 provider；进程被杀时系统会在 binder 死亡后自动清理测试 provider，不会留下一直生效的假 GPS。
- 应用内「清理」按钮可以立即停服务、删瓦片缓存、清空 SharedPreferences，不必等卸载。
- 卸载后：应用私有数据、AppOps 授权记录由系统一并删除；`/sdcard` 下没有任何本应用创建的文件。

## 已知限制（如实说明）

- 注入的坐标带有系统 mock 标记（`Location.isMock`），部分打卡、游戏类应用会检测并拒绝。**不 root、不刷机无法隐藏这个标记**，本应用也没有做任何对抗检测的处理。
- 需要开启开发者选项/USB 调试来授权；这是 Android 对 Mock Location 的硬性要求。
- 地图瓦片和地名搜索需要联网；瓦片来自 OpenStreetMap，请勿高频批量请求。
- 本应用只改定位，不改设备信息、不改基站/Wi-Fi 扫描结果。

## 构建

推送到 `main` 后，GitHub Actions 的 **Build MockMap APK** 工作流会用仓库 secret 里的固定签名密钥编译 `:mockloc:assembleRelease`，在 API 34 模拟器上安装、用 ADB 授权、验证 `dumpsys location` 里确实出现带 mock 标记的目标坐标、停止服务，然后卸载并检查无残留，最后上传 `MockMap-APK` 产物（解压得到 `MockMap.apk`）。固定签名意味着以后版本可以直接覆盖安装，不用先卸载。
