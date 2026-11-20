# 局域网双人中国象棋（LanXiangqi）

## 功能特性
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
6. **卸载零残留设计**：
   - **零存储权限**：`AndroidManifest.xml` 中不申请任何文件/存储权限（`READ/WRITE/MANAGE_EXTERNAL_STORAGE`）。
   - **纯内存运行**：对局状态与房间信息仅保存在运行内存中，不向 `/sdcard/`、`Downloads`、`Documents` 或外部应用目录写入任何文件。
   - **禁止系统备份残留**：已配置 `android:allowBackup="false"`、`android:fullBackupContent="false"` 及 `data_extraction_rules.xml` 全量排除规则，正常卸载后不会在手机中留下任何文件或云端/本地备份残留。

## 如何编译生成 APK
由于当前云端环境未预装 Android SDK 且无外网访问权限，已为您生成完整的 Android Studio 工程源码。请在本地电脑上按以下步骤编译安装：
1. 解压 `LanXiangqiAndroid.zip`。
2. 使用 **Android Studio**（建议 Hedgehog / Iguana / Ladybug 及以上）选择 `Open` 打开 `LanXiangqi` 文件夹。
3. 等待 Gradle 同步完成（需联网下载 AndroidX / Material 依赖）。
4. 连接安卓手机（开启 USB 调试）或点击菜单 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)** 生成安装包并安装到两台手机即可。
