# 楼层 UI：显式 opt-in 的本地虚构 fixture

## 配置与默认隔离

基线 HEAD：`51e4110`。只有精确 `-PfloorFixture=true` 才会：

- 将独立 `src/floorFixture/java` 加入 `androidTest`，不是 main/debug 源码。
- 添加 BOM `2025.09.00` 对齐的 `ui-test-junit4` 和测试 BOM。
- 仅该开关下向 debug 添加 `ui-test-manifest` 测试宿主 Activity。
- 使用固定 `LocalFloorFixtureRunner` 并默认选择 `LocalFloorFixtureTest`，
  不提供任意 runner 字符串配置。
- 给 debug 目标包添加 `.floorfixture`，使目标 APK 为
  `com.dorominis.app.floorfixture`，测试包使用其独立 `.test` 标识。

未传 / false / 其他值时：不加入 fixture 源码或上述测试依赖，runner 保持
原 `AndroidJUnitRunner`，debug applicationId 仍为原值。普通 debug 不带新增测试
Activity；这是源配置静态判断，尚未构建验证合并清单和依赖图。
生产组件、算法、消息仓库、设置持久化均未修改。

原 `.kt.example` 已保存在本次 workspace 的 `floor-fixture-archive/`，
仓库内不再保留未启用副本。当前 `.kt` 已接入条件源码目录，无须再改名启用。

## 场景与断言

- `createComposeRule` 直接挂载生产 `ChatFloorRail` / `RoundNumberFooter`。
- 四轮八条中文虚构消息、四个轮数行；仅构造内存 `ChatMessage` / `FlatChatItem`。
- 真实 `LazyColumn(reverseLayout = true)`，消息行高 360dp、视口 240dp，确保可滚动。
- tick 映射调用生产 `buildFloorRailTicks`，不抄分组、坐标映射或 activeTick 算法。
- 本地状态切换左 / 右 / 关闭；断言轨道贴边与关闭后不存在。
- 点首 / 中（第 5 条）/ 末消息，双向拖动；固定 240dp 视口的落点为高度
  0.042 / 0.566 / 0.958，对应绘制刻度中心，不点最外边缘。明确开启时钟
  autoAdvance，waitForIdle 后再作最多 5 秒的目标可见且滚动结束等待。
- `captureToImage` 只在内存检查高亮；跳过图像外沿，匹配主色内部像素，
  校验高亮中心与单一紧凑色带，不依赖单个抗锯齿边缘点，不存截图或改生产语义。
- 开始渲染前断言固定 runner、独立后缀目标包和空 Application，避免误指日常包。
- 四个轮数行逐一显示、关闭后不存在、重新开启可见；不写真实偏好。
- 文本气泡只是最小测试展示；生产轨道与轮数组件不是复制品。

## 运行隔离与小米并存路线（仅静态设计，未操作设备）

已采用最少改动的独立 applicationId + instrumentation 路线：
`-PfloorFixture=true` 编出的 debug 目标及测试 APK 与日常包分开安装，独立沙箱；
源码 fixture 只构造内存消息，不调用 ChatRepository 或 appearance_prefs。
现有两个显式 Provider authority 使用 `${applicationId}`，随包名区分，不会抢占
日常包 authority；传递依赖的合并清单仍需在首次执行前审阅。

固定 runner 用空 `android.app.Application` 替换生产 `MinisApp`，不执行其
`onCreate`，测试只启动 Compose 测试宿主，不挂载 ChatScreen。只从 instrumentation
入口运行，勿点此目标 APK 的正常 launcher：它仍继承生产清单，正常启动不经过
runner，会启动生产 Application。它不是一个已经完成清单裁剪的独立演示 App。

风险比较：同 applicationId 测试安装会覆盖日常安装，可能访问同一偏好/数据库，
因此不采用；当前后缀方案隔离包与沙箱，可在小米与日常包并存，不要求空白模拟器。
但 runner 不会自动移除 ContentProvider/AndroidX initializer，清单仍包含生产组件。
下一步最少落地检查是先审阅 opt-in 合并清单、确认两包实际 applicationId/测试目标、
Provider authority 与 initializer 无冲突，再只安装后缀包并执行固定测试类。
若需要“点图标即可运行且不含生产启动组件”的 fixture APK，则另增仅开关下合并的
最小清单，替换 Application、移除继承 launcher/自动初始化组件，仅保留测试宿主；
这超出本次三文件范围，不能把当前包冒充该成品。

本次未联网、下载、构建、安装、运行、清数据、卸载、操作设备或提交。
用户已授权小米测试，但本次明确只改配置并静态审阅；后续可选小米或 ARM64 模拟器，
不要求再次批准这次本地可逆启用。不得删改日常包数据或省略独立后缀。
新增测试依赖尚未解析，缓存是否齐全未知；离线缺库必须停止，不去掉 `--offline`。

## 执行命令（仅说明，未执行）

前提：本地 JDK 17+、项目要求的 Android SDK / NDK / CMake、Gradle 分发与所有
Maven 缓存、项目本地 AAR/原生依赖、签名材料均已准备好。仓库要求
`app/libs/rclone.aar` 等本地产物；本次未检查其齐全性，也未生成。

```sh
cd src/android
# 仅编译，不安装；含测试宿主 runner 的完整变体名称。
./gradlew --offline :app:assembleGithubDebug :app:assembleGithubDebugAndroidTest \
  -PfloorFixture=true

# 清单核对后，在已授权的小米或 ARM64 模拟器执行（API 26+）。
# 目标为独立后缀包，不覆盖日常包；无需卸载/清数据。
./gradlew --offline :app:connectedGithubDebugAndroidTest \
  -PfloorFixture=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.openminis.app.ui.chat.LocalFloorFixtureTest
```

## 验证边界

当前仅作源码与配置静态对照；未编译、未运行、未截图验收。不能据此声称
Kotlin/Compose API、runner、像素容差或实际手势已通过。实际启用时如出现 API
兼容问题，应先修测试模板，不改生产算法。像素断言是视觉抽样，不替代人工审阅。
左右/关闭及轮数开关测试的是 fixture 接线，不覆盖 `ChatScreen` 接线、设置页持久化、
真实消息分片、数据库、长会话或模型；这些不能由本场景推断为通过。
