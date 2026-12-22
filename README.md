# HomoLauncher

HomoLauncher 是面向 HarmonyOS 的 Minecraft Java 版启动器。

## 快速开始

### 直接下载

不想配置本地构建环境时，可以直接前往 [Nightly Release](https://github.com/jerry-271828/HomoLauncher/releases/tag/nightly)。Nightly 提供 `HomoLauncher-jre17-*.zip`、`HomoLauncher-jre25-*.zip` 两种成对安装包，以及单独的 entry HAP 与两个 JRE HSP：

- 成对 ZIP 含同一次构建、同一 `versionCode` 的 entry HAP 与一个 JRE HSP，这是推荐的下载方式。分别签名/安装时必须使用同一证书，并按 **HAP → HSP** 顺序操作。
- 单独的 `*.hap` / `*.hsp` 与 ZIP 内的文件完全一致，只是便于按需取用。

Nightly 提供的 HAP/HSP 均为**未签名**。不再发布多模块 App Pack（`.app`）：已确认小白调试助手 3.1 会把它拆开并先尝试安装 HSP，更新已有旧 entry 时会触发 `9568284 / install version not compatible`。源码已改用 Bundle Manager 的 `createModuleContext` 获取已安装 HSP 的真实资源目录，安装或解压异常会返回实际错误，而不会再笼统误报“请安装 HSP”。

### 从源码构建

环境要求：

- DevEco Studio 6.0.2 Release，或兼容 `modelVersion 6.0.2` 的更新版本
- HarmonyOS compile SDK 26.0.0；target/compatible SDK 为 HarmonyOS 6.0.2（API 22）
- Git

克隆仓库及其子模块：

```shell
git clone --recurse-submodules https://github.com/jerry-271828/HomoLauncher.git
```

如果已经克隆过仓库，请补充初始化子模块：

```shell
git submodule update --init --recursive
```

构建 26.2 渲染测试组件时，请先使用 JDK 25 或更新版本运行 `bash scripts/build-terrain-agent.sh`。也可以传入本机原版 26.2 客户端 jar 路径，一并检查各模式的字节码。生成的 `game/terrain-agent.jar` 由 CI 自动构建，未生成时本地启动会提示并跳过测试。

随后用 DevEco Studio 打开仓库根目录，等待项目同步完成，然后执行：

**Build > Build Hap(s)/App(s) > Build Hap(s)**

JRE 是动态 HSP，还需要构建实际使用的模块（推荐 `jre25`）：

```shell
hvigorw --mode module -p module=jre25@default -p product=default -p buildMode=release assembleHsp --no-daemon
```

多模块 App Pack（`assembleApp`）已不再作为发布产物；仅在确认安装器会把所有模块作为同一事务提交时才有意义，日常安装请使用 HAP + HSP。

如果更新过 `libs/launcher.har`，应先清理工程根目录的 `oh_modules` 以及 `libs/jre17`、`libs/jre25` 的 `oh_modules` 和 `build`，再重新同步依赖。`file:` 依赖的旧缓存可能继续把未签名 `.so` 打进 HSP。

仓库中的默认配置不包含个人证书、密码或本机 SDK 绝对路径，无需修改 `build-profile.json5` 即可生成未签名产物。主要输出位置为：

```text
entry/build/default/outputs/default/       # entry HAP
libs/jre17/build/default/outputs/default/  # jre17 HSP
libs/jre25/build/default/outputs/default/  # jre25 HSP
```

## 本地签名

需要安装签名包时，请在 DevEco Studio 的 **Project Structure > Signing Configs** 中创建或选择自己的调试签名，再重新构建。entry HAP 与所选 JRE HSP 必须使用同一证书/Profile，并保持相同 `bundleName`、`versionCode`、`versionName` 与 API release type。

证书路径、密码和签名配置属于本机私有信息，请勿提交到仓库。仓库默认保留空的 `signingConfigs`，以保证不同开发环境可以直接打开和构建。

## 云端构建

推送到 `master` 后，[GitHub Actions](https://github.com/jerry-271828/HomoLauncher/actions/workflows/build-hap.yml) 会自动：

1. 拉取全部子模块并安装依赖。
2. 使用仓库中的可移植配置构建 release HAP、JRE HSP 和完整 APP。
3. 拒绝包含个人签名或本机绝对路径的工程配置。
4. 检查 LWJGL 增量补丁，以及 HAR 与最终 HSP 中的原生库签名和内容，拒绝陈旧依赖缓存。
5. 回读最终 HAP/HSP/APP，确认 bundle 身份、`versionCode` 和 entry/jre17/jre25 模块完整一致。
6. 检查 HAP 中是否存在会导致小白调试助手解析失败的零长度资源。
7. 生成按 JRE 配对的安装 ZIP，并更新 [`nightly` 预发行版](https://github.com/jerry-271828/HomoLauncher/releases/tag/nightly)。

## 小白调试助手兼容性

旧的云端构建包可能在选择文件时提示：

```text
RangeError (length): Invalid value: Valid value range is empty: -1
```

该问题与 HAP 文件名中的 `unsigned` 无关，原因是包内存在零长度资源值。当前源码已经修复，云端工作流也会在发布前自动检查这类资源；建议直接使用最新 Nightly 构建。

小白调试助手 3.1 对多模块 APP 的处理不是原子安装：它生成的模块队列会把 HSP 放在 entry HAP 前。设备已有较低版本 entry 时，先装较高版本 HSP 会报：

```text
code:9568284 error: install version not compatible
```

这不表示下载的 HAP/HSP 不是最新版本。请选择同一个 `HomoLauncher-jre*-*.zip` 中的两个文件，用同一证书/Profile 签名，先安装 HAP，成功后再安装 HSP。Nightly 已不再提供 APP，正是为了避免这条路径。

## 26.2 区块渲染测试

使用同一次构建的 HAP 和 jre25 HSP。在“全局选项”或当前生效的“版本选项”里选择“区块渲染测试”，重新启动游戏。先用同一存档、相同视距和 OPENGLV4，沿同一路线高速飞过水面。建议每轮重复三次，留意细长三角形、整块漂移和卡顿。

| 模式 | 作用 |
| --- | --- |
| 延迟复用缓冲（测试版默认） | 保留原版透明排序，等 GPU 完成提交后再归还旧区块的显存范围 |
| 原版对照 | 只记录数据，保留原版缓冲和排序逻辑 |
| 上传前等待 GPU | 用全局同步判断是否对提交时序敏感，可能明显掉帧 |
| 暂停半透明重排序 | 保留初次排序，移动时不更新排序，透明物体的遮挡可能变化 |
| 独立区块坐标缓冲 | 每批改用新的区块参数缓冲，增加显存分配开销 |
| 关闭测试 | 完全停用渲染组件 |

每种模式在下载目录自动写入单独的 `homl-render-<模式>.log`，下次用同一模式启动时覆盖。启动器的导出功能同时报告本次游戏日志和崩溃报告的保存状态。详细渲染日志会读取 GL 错误，在 OPENGLV4 上抽样对比显卡缓冲，可能改变复现概率，建议先在关闭时对照。只分享本次测试所需的日志，发送前检查聊天内容、用户名和服务器地址。
