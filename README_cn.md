Sapling
===========

[![Sapling Releases](https://img.shields.io/github/v/release/BrokenDreamStar/Sapling?include_prereleases&label=release&logo=github)](https://github.com/BrokenDreamStar/Sapling/releases)
[![Sapling Downloads](https://img.shields.io/github/downloads/BrokenDreamStar/Sapling/total?color=0&logo=github)](https://github.com/BrokenDreamStar/Sapling/releases)

> 基于 [Paper](https://github.com/PaperMC/Paper) 与 [Leaves](https://github.com/LeavesMC/Leaves) 的 Minecraft 26.x 生电与插件兼容服务端

## 核心特性

- **100% Paper 插件兼容**：坚守 Paper/Bukkit API 与事件语义兼容，支持 `papermc:paper` / `leavesmc:leaves` / `sapling:sapling` 品牌检测。
- **原版机制恢复与生电协议**：继承 Leaves 原版行为恢复配置（`leaves.yml`）与客户端生电协议支持。
- **Fabric Carpet / GCA / COA 假人体系**：完整移植 Carpet `/player` 动作系统并内置 `/bot` 持久化、编组、常驻假人、背包 GUI、自动补货与细粒度 `sapling.bot.*` 权限。
- **强化版 Leavesclip Mixin 子系统**：打通 `PREINIT -> INIT -> DEFAULT` 完整生命周期并支持 `JAVA_25`。
- **严格行为中立的性能优化**：零 RNG 扰动、零 Tick 顺序改动的微架构优化，全部可配置开关。

## 对于服务器管理员

Sapling 使用 `leavesclip`（Paperclip 衍生启动器）分发，可通过 [Releases](https://github.com/BrokenDreamStar/Sapling/releases) 下载构建产物，或参考下方指南自行构建。

- 管理命令同时支持 `/sapling` 与 `/leaves`（例如 `/sapling reload`、`/sapling update`、`/sapling config`、`/sapling report`）。
- 启用 Mixin 插件支持可在启动参数中添加 `-Dsapling.enable.mixin=true`（兼容 `-Dleavesclip.enable.mixin=true`）。

## 自行构建

环境要求：**JDK 25**、Git 及正常网络环境。

```bash
git clone https://github.com/BrokenDreamStar/Sapling.git
cd Sapling
./gradlew applyAllPatches
./gradlew createLeavesclipJar
```

构建完成后可在 `leaves-server/build/libs/sapling-<mcVersion>-<buildNumber>.jar`（例如 `sapling-26.3-1.jar`）获取可直接运行的服务端核心。

## 参与贡献

请阅读 [贡献指南](docs/CONTRIBUTING_cn.md)（[English](docs/CONTRIBUTING.md)）。
