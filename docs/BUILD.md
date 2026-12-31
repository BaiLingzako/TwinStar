# 从源码搭建双子星

本文面向 Windows x64。示例使用 PowerShell。已有匹配的服务器、前置、平台插件和 SDK 时，可以从[首次编译作者项目](#首次编译作者项目)开始。不要用单独下载的上游 Pumpkin 或其他版本的 WIT 替换本套组件。

## 1. 取得配套源码

安装 Git、Python 3.11 或更高版本、JDK 25、Rust stable 的 MSVC 工具链、Visual Studio 2022 C++ 构建工具和 Windows SDK。保证 `java`、`javac`、`cargo`、`rustc`、`cmake` 和 `ninja` 在当前终端可用。本轮使用 Rust 1.100.0。建议用较短的工作目录。

从空的父目录执行，两个仓库需要保持以下同级名称。已克隆时，从核对版本开始即可。

```powershell
git clone https://github.com/BaiLingzako/TwinStar.git
git clone https://github.com/BaiLingzako/Pumpkin-TwinStar.git
$rev = (Get-Content -Raw .\TwinStar\pumpkin.rev).Trim()
git -C .\Pumpkin-TwinStar checkout --detach $rev
if ((git -C .\Pumpkin-TwinStar rev-parse HEAD) -ne $rev) { throw "Pumpkin version mismatch" }
```

切换 TwinStar 版本时同步更新另一侧。插件 API、生成的 WIT、注册规则和网络协议需要一起核对。仅按文件名或前置模组的版本号不能判断两份源码能否配套。

## 2. 构建服务器和原生插件

在两个仓库的父目录执行。首次构建需要 Cargo 依赖。Pumpkin 的[构建脚本](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-data/build.rs)在没有原版数据包时会取 26.4.1 的服务端文件。也可以在当前会话把 `PUMPKIN_MINECRAFT_SERVER_JAR` 指向本机已有的对应原版服务端 JAR。

```powershell
cargo build --locked --release --manifest-path .\Pumpkin-TwinStar\Cargo.toml -p pumpkin --bin pumpkin
Set-Location .\TwinStar
cargo test --locked --release --manifest-path native/Cargo.toml --lib
cargo build --locked --release --manifest-path native/Cargo.toml --lib
```

本文假设 Cargo 输出到默认目录。如果设置了 `CARGO_TARGET_DIR`，请从指定位置取文件。编译参数和性能对照见[验证条件](VALIDATION.md)。

## 3. 构建 Fabric 前置和作者 SDK

以下命令从 TwinStar 仓库根目录开始。编译所需的 JAR 列在[主清单](../client/dependencies.json)和[验证清单](../client/probe-dependencies.json)。每条都提供预期文件名、来源和 SHA-256。请使用对应版本的本机依赖。构建脚本会核对内容，仓库不含游戏程序。

1. 创建 `.build/client/deps/` 目录，将两个清单列出的 JAR 按清单文件名放在它的第一层。客户端游戏 JAR 应为 `client-26.4.1.jar`。
2. 在同一终端执行以下命令。第一条还会运行 Java 自检，第二条生成 SDK 和本机路径配置。

```powershell
python -X utf8 -I -B tools/client.py
python -X utf8 -I -B tools/sdk.py
```

| 产物 | 相对 TwinStar 根目录的路径 |
| --- | --- |
| 分支服务端 | `../Pumpkin-TwinStar/target/release/pumpkin.exe` |
| 平台原生插件 | `native/target/release/twinstar.dll` |
| Fabric 前置 | `.build/twinstar/runtime/twinstar.jar` |
| 完整 SDK | `.build/twinstar/sdk/` |

仓库里的 `kit/` 只含开发工具、手册和模板的一部分。生成的 SDK 还含配套的 Rust 接口、WIT、可选依赖、Java 依赖清单和前置模组。把作者工程保留在 SDK 外部。

## 首次编译作者项目

从 TwinStar 根目录进入生成的 SDK。已经收到独立 SDK 时，直接打开其中含 `ts.py`、`paths.json` 和 `java-deps.json` 的目录。以下命令只需在建立新工程时执行一次。

```powershell
Set-Location .\.build\twinstar\sdk
python -X utf8 -I -B .\ts.py new nightfall ..\nightfall --block
```

`ts.py build` 固定离线编译。如果 Cargo 缓存为空，先在能联网的环境执行下一条命令。下面仅取 Windows MSVC 所需的依赖。确保使用 SDK 的 `paths.json` 中 `cargo_home` 指向的同一缓存。已有完整缓存可跳过。

```powershell
cargo fetch --target x86_64-pc-windows-msvc --manifest-path ..\nightfall\server\Cargo.toml
```

然后构建并检查这份作品。

```powershell
python -X utf8 -I -B .\ts.py build ..\nightfall
python -X utf8 -I -B .\ts.py check ..\nightfall\target\twinstar\nightfall
```

**SDK 换过位置时**，默认路径可能不再成立。可以用 `configure` 向自己指定的本机目录查找依赖。下例中的目录需改成实际安装位置，输出文件须尚未存在。改名过的 JAR 可以作为单独文件参数传入。若项目也移动了，请核对项目 `server/Cargo.toml` 中 SDK 的路径。

```powershell
python -X utf8 -I -B .\ts.py configure ..\local-paths.json D:\Game\libraries D:\Game\mods D:\Game\versions\26.4.1\26.4.1.jar
python -X utf8 -I -B .\ts.py build ..\nightfall --paths ..\local-paths.json
```

## 安装到测试环境

1. 建立独立服务端目录，复制 `pumpkin.exe`。在这个目录执行 `.\pumpkin.exe --init-settings`，检查生成的 `pumpkin.toml`。保留原配置里的其他必要选项，避免重复声明 TOML 表。
2. 启用 Java 网络和原生插件，关闭插件热重载、Bedrock 和管理协议。不要启用世界转换模式。第一次测试推荐只监听本机，选择未使用的端口和新世界。下表只列关键选项。
3. 将 `twinstar.dll`、`ts_nightfall.dll` 和 `ts_nightfall.json` 放到服务端 `plugins/`。从作者输出目录的 `world/datapacks/` 复制整个 `nightfall` 文件夹到实际世界的 `datapacks/`。数据包顶层应有 `pack.mcmeta`。
4. 使用 Minecraft Java 26.4.1、Fabric Loader 0.20.1 和 Java 25。客户端 `mods/` 放入 Fabric API 0.170.1+26.4.1、`twinstar.jar`、`nightfall.jar`。每个安装该作品的玩家都需要对应客户端文件。
5. 在服务端目录运行 `.\pumpkin.exe`，检查启动日志中的 `TWINSTAR_READY`。仅此例时应显示 `modules=1 items=1`。进服后在控制台执行 `give 玩家名 nightfall:tile 3`，放置、右键切换并观察其他玩家视角。用 `stop` 正常保存，重新进入查看状态。

| 设置 | 参考值 |
| --- | --- |
| `default_level_name` | `"twinstar-world"` |
| `networking.java.enabled` | `true` |
| `networking.java.address` | `"127.0.0.1:25565"` |
| `networking.bedrock.enabled`、`networking.management.enabled` | `false` |
| `plugins.enabled` | `true` |
| `plugins.hot_reload` | `false` |

## 排查问题

| 现象 | 先核对什么 |
| --- | --- |
| `missing` 或 `mismatched` JAR | 核对清单、SDK 路径和文件摘要。前置构建需要两份依赖清单 |
| Cargo 离线找不到包 | 检查目标平台、`cargo_home` 和项目的锁文件。新增依赖时按[手册](../kit/README.md)审阅依赖变更 |
| 启动出现 `TWINSTAR_BLOCKED` | 先看报错的阶段、作者和键名，核对插件、声明和[已有世界](../kit/README.md#对照已有世界)。不要删除登记表来跳过检查 |
| 连接校验失败 | 核对版本配对、双端作者集合、`wire` 和清单。先用一份示例在新世界排查 |
| 能放置却没有掉落 | 检查实际世界名和数据包层级，确认加载的是同一份作者包 |

[返回项目首页](../README.md) · [作者手册](../kit/README.md) · [验证条件和限制](VALIDATION.md)
