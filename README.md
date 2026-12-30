# 双子星 TwinStar

<img src="brand/TwinStar-Fabric.png" width="80" alt="TwinStar">

让 Fabric 客户端模组和 Pumpkin 原生插件共同定义一份游戏内容。双子星负责跨端注册、连接协商、世界存档与通信。模组作者负责模型、交互界面、消息格式和玩法，插件仍然可以直接使用 Pumpkin 的 API。

项目处于开发阶段。当前验证环境为 Windows x64、Minecraft Java 26.4.1、Fabric Loader 0.20.1 和 Fabric API 0.170.1+26.4.1。请使用独立测试世界。尚未完成全量玩法验收与性能复核。

| 运行组件 | 作用 |
| --- | --- |
| [Pumpkin-TwinStar](https://github.com/BaiLingzako/Pumpkin-TwinStar) | 在世界加载前准备注册表，管理世界记录，并为原生插件提供服务端接口 |
| [twinstar.dll](native/) | 服务器上的 Pumpkin 原生插件，核对作者声明并处理消息路由 |
| [twinstar.jar](client/) | 玩家安装的 Fabric 前置，注册类型并与服务端核对约定 |

[作者手册](kit/README.md) · [通信](kit/CHANNELS.md) · [物品与合成](kit/STACKS.md) · [方块](kit/BLOCKS.md) · [库存与菜单](kit/STATE.md) · [实体与状态效果](kit/ENTITIES.md) · [并行调度](kit/PERFORMANCE.md)

## 从源码构建

在同一个父目录克隆两份仓库。请用 [pumpkin.rev](pumpkin.rev) 指定的提交匹配服务端和原生插件接口。以下命令适用于 PowerShell，需安装 Git、Rust stable MSVC 及 C++ 构建工具、JDK 25、Python 3.11 或更高版本。

```powershell
git clone https://github.com/BaiLingzako/TwinStar.git
git clone https://github.com/BaiLingzako/Pumpkin-TwinStar.git
git -C Pumpkin-TwinStar checkout --detach (Get-Content TwinStar/pumpkin.rev)
cargo build --locked --release --manifest-path Pumpkin-TwinStar/Cargo.toml -p pumpkin --bin pumpkin
Set-Location TwinStar
cargo test --locked --release --manifest-path native/Cargo.toml --lib
cargo build --locked --release --manifest-path native/Cargo.toml --lib
```

将本机已有的 Java 编译依赖按 [依赖清单](client/dependencies.json) 和 [测试清单](client/probe-dependencies.json) 中的文件名放在 `.build/client/deps/`。脚本只从该目录读取并校验 SHA-256。仓库不含游戏文件。

```powershell
python -X utf8 -I -B tools/client.py
python -X utf8 -I -B tools/sdk.py
```

构建产物为 `../Pumpkin-TwinStar/target/release/pumpkin.exe`、`native/target/release/twinstar.dll` 和 `.build/twinstar/runtime/twinstar.jar`。作者手册里的命令在生成的 `.build/twinstar/sdk/` 目录执行。首次离线编译作者项目之前，需在同一个 Cargo 缓存中备好依赖。

服务端必须启用原生插件，关闭插件热重载、基岩版和管理协议。将 `twinstar.dll` 与受信任的作者插件、同名声明文件放到服务器 `plugins/`，将 `twinstar.jar` 与 Fabric API、对应的作者模组放到玩家端 `mods/`。添加或调整作者内容后重启，先备份世界并核对已有世界的类型记录。

## 来源

服务端分支保留 [Pumpkin 的许可证](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/twinstar/LICENSE)。生成的开发资料包含随对应上游组件提供的许可文件。本仓库尚未为双子星自有代码与标志指定单独的对外许可。
