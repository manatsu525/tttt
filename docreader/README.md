# 轻阅文档 (DocReader)

一款面向 Android 手机设计的轻量化全能文档阅读器，采用严格的 **纯沙盒无残留架构**，支持在手机上流畅阅读常见办公文档与纯文本格式。

## 支持格式

- **Word**：`.docx`（支持标题层级、粗斜体/下划线/删除线、列表、表格横向滚动与内嵌图片），以及旧版 `.doc` 文本提取预览
- **Excel**：`.xlsx`（支持多工作表标签切换、共享字符串、行列标题固定与数值对齐），以及 `.csv` / `.tsv`
- **PowerPoint**：`.pptx`（按原始顺序展示幻灯片卡片、文字层级、表格、图片与可折叠演讲者备注）
- **PDF**：`.pdf`（基于 Android 原生 `PdfRenderer` 高清分页渲染，支持缩放、页码跳转与夜间反色）
- **Markdown**：`.md` / `.markdown`（完整支持 GFM 表格、代码块、任务清单与引用）
- **纯文本 / 代码**：`.txt` / `.log` / `.json` / `.xml` / `.html` 等，自动识别 UTF-8 与 GB18030 中文编码

## 无残留卸载设计

- 不申请任何外部存储权限（无 `WRITE_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`）
- 通过系统 SAF（`ACTION_OPEN_DOCUMENT`）与 `ACTION_VIEW` 直接读取文件，不在 `/sdcard` 创建任何目录
- 清单配置 `android:allowBackup="false"` 与 `android:hasFragileUserData="false"`，所有最近记录与临时缓存均保存在应用私有沙盒目录，退出阅读器自动清理临时缓存，卸载时由系统 100% 清空

## GitHub Actions 编译

每次推送至 `main` 分支或手动触发 `Build Android DocReader APK` 工作流时，GitHub Actions 会自动：
1. 编译 `DocReader.apk` 并运行多格式解析单元测试
2. 在 Android 14 (API 34) 模拟器上验证安装、文档阅读、设置持久化以及卸载后零文件残留
3. 上传可安装的 `DocReader-APK` 构建产物
