<div align="center">

<img src="app/src/main/res/drawable/icon.png" width="120" alt="LemonBox" />

# 🍋 LemonBox

**把链接交给柠檬盒 —— 开源的 Android 网盘 / 视频分享链接解析与下载工具**

粘贴分享链接，浏览网盘文件、高速下载、在线预览。支持多线程分片下载与断点续传。

[![License](https://img.shields.io/badge/license-AGPL--3.0-blue?style=flat-square)](./LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android-3DDC84?style=flat-square\&logo=android\&logoColor=white)](#构建)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square\&logo=kotlin\&logoColor=white)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-MD3Expressive-4285F4?style=flat-square\&logo=jetpackcompose\&logoColor=white)](https://developer.android.com/jetpack/compose)

[功能](#功能) · [支持平台](#支持平台) · [使用](#使用) · [构建](#构建) · [免责声明](#免责声明)

</div>

***

> 🍋 **LemonBox 完全免费开源**，任何收费版本均为二次打包，与本项目无关。

> **本项目基于开源项目 [YunX（云析）](https://github.com/CYQawa/YunX) 开发**，由 WorkBuddy 中的 **Hy4 flash** 定制改造：换成柠檬黄主题、清理原项目的社群/捐赠/公告等引流内容、把更新通道指向本仓库。原项目版权归 [CYQawa](https://github.com/CYQawa) 所有，本项目遵循其 AGPL-3.0 协议开源。

## 功能

- **网盘分享链接解析** —— 识别各网盘分享链接，自动匹配提取码，浏览分享内容
- **视频链接解析** —— 解析短视频/社交平台的直链与图集
- **高速下载** —— Range 分片并发 + 断点续传，并发上限 32
- **在线预览与播放** —— 图片 / 视频 / 音频在线播放，网盘文本文件在线打开
- **图集两列网格** —— 图文笔记铺成两列，支持翻页 / 放大 / 多选批量下载
- **下载自动归组** —— 文件夹或批量图片收纳成可折叠分组
- **临时转存清理** —— 取链后的临时转存自动清理
- **多平台登录** —— WebView Cookie / 账号密码 / 短信验证码等多种方式
- **认证备份** —— 用户口令派生密钥，AES-GCM 加密 Cookie / JWT 备份
- **凭证本地存储** —— 账号凭证仅保存在设备本地，不上传服务器
- **剪贴板识别** —— 复制分享链接后提示一键粘贴解析

## 支持平台

**网盘**：夸克、UC、迅雷、百度、123 云盘、139（和彩云）、115、光鸭、蓝奏云、蓝奏云优享版

**视频 / 图集**：抖音、小红书、快手、微博、AcFun、哔哩哔哩、Pixiv

> 其余网盘 / 视频平台暂未支持，欢迎提 issue。

## 使用

1. 在「账号」页登录需要使用的网盘账号
2. 在「解析」页粘贴链接（可带提取码）
3. 网盘链接浏览分享内容、点文件取下载直链；视频链接在结果页预览或下载
4. 在「下载」页查看进度，支持暂停 / 继续 / 删除 / 打开

## 构建

要求：minSdk 26，targetSdk 34，compileSdk 36，Gradle 9.0.0。

```bash
git clone https://github.com/LemonX-Studio/LemonBox.git
cd LemonBox
# 用 Android Studio 打开，或在命令行：
./gradlew assembleRelease
```

正式签名需要注入四个环境变量（证书不要提交进仓库，`.gitignore` 已排除 `*.jks`）：

```bash
export YUNX_KEYSTORE_FILE=/path/to/your.jks
export YUNX_KEYSTORE_PASSWORD=...
export YUNX_KEY_ALIAS=...
export YUNX_KEY_PASSWORD=...
```

## 下载镜像

应用内「设置 → 网络与更新 → GitHub 下载镜像」可自定义镜像前缀，默认使用 gh-proxy 的 IPv4 优选节点 `https://v4.gh-proxy.org/`（其它可选：主站 `https://gh-proxy.org/`、IPv6 `https://v6.gh-proxy.org/`）。

## 免责声明

本项目仅供个人学习与技术交流，请勿用于商业用途。下载内容版权归原作者所有，请在下载后 24 小时内删除。使用本项目产生的任何后果由使用者自行承担。

网盘账号凭证（Cookie / Token）仅保存在本机，不会上传到任何服务器。本项目按「现状」提供，不保证解析成功率与下载速度。

## 开源协议

本项目基于 [GNU AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.html) 协议开源，详见根目录 [LICENSE](./LICENSE)。因基于 YunX 开发，保留原作者 CYQawa 的版权声明。
