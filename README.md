# 瞬影 ShadowLoc

> **v1.2.0** — 右下角「工具 ›」改为「设置 ›」，四项：Key 设置 / 收藏管理（重命名·删除·JSON 导入导出）/ 一键自检（含 adb 命令复制）/ 关于（版本检查 GitHub Releases · 仓库 · 作者邮箱 1797858757@qq.com）。地图选点页删掉网页自带坐标条，消除与原生坐标、SDK 版权条的文字重叠。版本号 1.2.0（versionCode 9）。应用名：**瞬影**（牌头英文保留 SHADOWLOC）。
>
> **v1.1.6** — 弹窗桃色真根因修复：关闭 M3 elevation overlay（surface tint）——M3 默认把 colorPrimary（安全橙）按海拔 ~10% 混入弹窗容器（paper ⊕ 橙 α≈0.10 = #F3DFD4，与截图采样三通道吻合）。版本号 1.1.6（versionCode 8）。应用名：**瞬影**（牌头英文保留 SHADOWLOC）。
>
> **v1.1.5** — 弹窗容器背景改为直接色值（绕开 `?attr/colorSurfaceContainerHigh`，屏蔽 Android 12+ 壁纸取色/厂商主题覆盖导致的桃色正文）+ 悬浮窗最小化钮支持任意拖动。版本号 1.1.5（versionCode 7）。应用名：**瞬影**（牌头英文保留 SHADOWLOC）。
>
> **v1.1.4** — 弹窗「墨头橙线」定制（方案 C 确认稿）+ 方角修正 + 悬浮窗最小化修复。版本号 1.1.4（versionCode 6）。应用名：**瞬影**（牌头英文保留 SHADOWLOC）。
>
> **v1.1.3** — 修复弹窗全部闪退（自定义标题样式缺 layout_width）+ 悬浮窗最小化（首版）。
>
> **v1.1.0** — 界面按设计方案 C「高可视标识」重做：纸底 `#F2F1EC` + 墨线 `#101010` + 唯一的安全橙 `#FF4D00`，
> 坐标是整屏唯一主角；应用图标取「地球经纬 + 橙色定位针」（构图参考影梭，配色沿用纸墨橙）。

一个基于 **Android 官方调试 API** 的模拟定位 App（免 Root），参考开源项目
[影梭 GoGoGo](https://github.com/ZCShou/GoGoGo) 的实现思路，用 Kotlin 重写为轻量原型：

- 地图选点（WebView + 高德 JS API 2.0，另附百度与免 Key 兜底）
- 地点搜索（高德 Web 服务 优先，无 Key 时自动退回 Photon / Nominatim）
- 固定点注入 + 悬浮摇杆连续移动（步行 / 跑步 / 骑行 / 驾车）
- 前台服务 + 通知栏停止
- 收藏地点、坐标手动输入、GCJ-02 / WGS-84 / BD-09 互转
- 收藏点可命名：保存时输入名字，长按条目可**重命名 / 删除**，点击即切换坐标

---

## 一、怎么跑起来

### 1. 编译

工程里只有 `gradle-wrapper.properties`，没有 wrapper jar。用 Android Studio 打开根目录，
它会自动下载 Gradle 8.6；或者本机有 Gradle 时执行：

```bash
gradle wrapper --gradle-version 8.6
./gradlew assembleDebug
```

要求：JDK 17、Android SDK 34、AGP 8.2.2、Kotlin 1.9.22。

### 1.1 本机已验证的构建结果

已用一套便携工具链（JDK 17.0.21 + Gradle 8.6 + cmdline-tools + platform 34 + build-tools 34.0.0，
装在工程外的 `.toolchain/`，不改系统环境）真跑过：

| 项 | 命令 | 结果 |
|---|---|---|
| 编译打包 | `gradle assembleDebug` | **BUILD SUCCESSFUL**，`app-debug.apk` 5.7 MB（v1.1.0 / versionCode 2） |
| 单元测试 | `gradle testDebugUnitTest` | **5/5 PASS**（坐标换算 round-trip、偏移量级、境外不偏移、经度收缩） |
| 静态检查 | `gradle lintDebug` | **0 error**，20 warning（余下多为对话框里的硬编码文案与 10sp 以下字号） |
| 签名 | `apksigner verify` | v2 scheme 通过，debug 证书 |

编译期只有 2 类警告：`MockUtils` 的 `checkOpNoThrow` 弃用（已注释说明）、
`ProviderProperties` 常量的 `InlinedApi`（Java 编译期常量内联，API 26 上与 `Criteria` 数值相同）。

### 1.2 界面与图标（v1.1.0）

设计语言取自电力与交通标识牌：**3dp 墨色描边、0 圆角、超粗坐标数字、橙色只出现在"现在可以动手"的那一个按钮上**。
主按钮带 5dp 硬投影，按下时块整体落进影子（不是阴影变淡，是消失），这两个状态都在 `bg_go_orange.xml` / `bg_go_ink.xml` 里。

| 令牌 | 值 | 用途 |
|---|---|---|
| 纸 | `#F2F1EC` | 内容底色 |
| 墨 | `#101010` | 牌头、主操作、所有描边 |
| 安全橙 | `#FF4D00` | 仅主按钮与顶部授权徽章 |
| 细线 | `#D5D4CE` | 台账行分隔 |
| 灰 | `#6B6F72` | 辅助文字 |

字体：数字与拉丁字母用 **Anton**（`res/font/anton.ttf`，170 KB，压缩体），中文由系统黑体接住——
Anton 没有中文字形，两者混排时正好形成"仪表读数 + 说明文字"的层级。
全局组件圆角在 `themes.xml` 里压成 0（`shapeAppearanceSmall/Medium/LargeComponent`）。
**弹窗是独立窗口，主题链不走 Activity 的 shape 三档**——`ThemeOverlay.ShadowLoc.Dialog`
覆盖了整套 `colorSurfaceContainer*`（压成纸色）与 shape 三档（压成 0 圆角），并自定义了标题/正文字形；
三个输入弹窗的 `TextInputLayout` 统一用 `Widget.ShadowLoc.InputBox`（方角、默认细墨线、聚焦转橙）。
注意 `android:dialogCornerRadius` 需要 API 28，minSdk 26 下不可用，靠 shapeAppearance 覆盖即可。

| 新资源 | 作用 |
|---|---|
| `drawable/block_orange_shadow.xml`、`block_orange_flat.xml` | 主按钮的"带影子 / 落进影子"两态 |
| `drawable/bg_go_orange.xml`、`bg_go_ink.xml` | 开始 / 停止两种主按钮（后者墨块 + 橙色投影） |
| `drawable/bg_block_outline.xml` | 次级按钮：2dp 墨框，按下反白成墨底 |
| `drawable/bg_seg_group.xml`、`bg_seg_item.xml` | 速度 / 底图分格，选中格反白 |
| `drawable/bg_results.xml` | 搜索结果浮层：纸面 + 3dp 墨框 + 5dp 硬投影 |
| `drawable/ic_launcher_foreground.xml` | 图标矢量：地球经纬（外环 / 经线 / 赤道 / 纬线）+ 中央橙色水滴定位针，全部落在 66dp 安全区内 |

图标同时导出了 `design/icon-512.png`（512×512 位图）与 `design/icon-preview.html`（圆形 / 圆角方形遮罩对照、48/72/96dp 缩略）。
图标只放在 `mipmap-anydpi`（minSdk 26，无需旧版 PNG 兜底），`monochrome` 层复用同一矢量供主题图标使用。

主界面的杂项入口收进右下角**设置 ›**：Key 设置 / 收藏管理（JSON 导入导出）/ 一键自检 / 关于，避免杂项按钮抢走读数区的注意力；
顶部"已授权 / 未选择"徽章本身可点，点一下直接回到授权引导流程。

> **本轮状态**：UI 与图标改完、已出包（v1.1.0），`assembleDebug` / 单测 / `lintDebug` 全部通过。

> 尚未做**真机/模拟器运行测试**：本机未启用 WHPX/Hyper-V，也未连接设备。
> 运行期的关键验证（见下面第 4 节）需要在手机上按「验证注入是否生效」那一节做。

### 2. 让系统允许注入（关键一步，不做这一步必然失败）

App 内部会检测并引导，手动操作是：

**设置 → 关于手机 → 连点「版本号」7 次** 开启开发者选项 →
**开发者选项 → 选择模拟位置信息应用 → 瞬影**

部分机型把这一项藏起来了，用 adb 兜底：

```bash
adb shell appops set com.shadowloc android:mock_location allow
adb shell settings put secure mock_location com.shadowloc
```

设置完把 App 强制停止再打开。

> **如果列表里找不到「瞬影」**：这个列表是系统按「应用清单里有没有声明
> `android.permission.ACCESS_MOCK_LOCATION`」来枚举候选的，所以清单里必须有这条声明
> （`AndroidManifest.xml` 顶部，带 `tools:ignore="MockLocation,ProtectedPermissions"`）。
> 删掉它 → 本应用直接从列表里消失。这条权限本身拿不到授权，真正生效的是选中后授予的
> app-op `android:mock_location`；但"被列出来"和"拿到权限"是两件事，声明是前者的必要条件。

### 3. 授权

- **定位权限**：必须。Android 12+ 调 `addTestProvider` 要求应用同时持有 `ACCESS_FINE_LOCATION`，
  否则直接 `SecurityException`。
- **通知权限**（Android 13+）：前台服务通知要用，拒绝了服务仍能跑但通知不显示。
- **悬浮窗**：只有摇杆需要，不授权不影响固定点注入。

### 4. 验证注入是否生效

```bash
adb shell dumpsys location | grep -A5 "last location"
```

或者随便打开一个地图 App 看蓝点。

---

## 二、地图 Key

| 来源 | 要求 | 坐标系 |
|---|---|---|
| 高德 JS API 2.0 | 控制台建「Web 端(JS API)」Key，**安全域名建议留空** | GCJ-02 |
| 百度 JS API GL | 建「浏览器端」ak，注意 Referer 白名单 | BD-09 |
| 免 Key（Leaflet + 高德瓦片） | 什么都不用填，默认就用这个 | GCJ-02 |
| 高德 Web 服务（仅地点搜索） | 建「Web 服务」类型 Key，与上面 JS Key **不通用** | GCJ-02 |

界面右上角「Key」按钮填，存在 SharedPreferences。
高德 Key 填了但加载失败，通常是安全域名限制；直接切「免Key」即可，选点精度一样。

### 地点搜索

选点页顶部有搜索框，输入「西湖文化广场」「文三路 90 号」这类关键词即可，点结果自动移图+落点。

按可靠度依次尝试，第一个出结果就返回（`GeoSearch.kt`）：

| 顺序 | 数据源 | Key | 坐标 | 国内可达性 |
|---|---|---|---|---|
| 1 | 高德 `restapi.amap.com/v5/place/text` | 需「Web 服务」Key | GCJ-02 直接用 | ✅ 稳 |
| 2 | Photon（komoot 的 OSM 地理编码） | **免 Key** | WGS-84 → 转 GCJ-02 | ⚠️ 一般，境外服务 |
| 3 | Nominatim | **免 Key** | WGS-84 → 转 GCJ-02 | ❌ 经常 TLS 被 reset |

**v3 → v5（v1.1.1 起改动）**：v3 老库对「青岛旅游集团」这类简称匹配不出来（返回一堆含"旅游"的
周边 POI），官方 App 却能搜到——差在两点：官方 App 用新库，且带定位上下文。所以：

- 接口升级到 **v5 搜索 2.0**（`show_fields=name,address,location`，`page_size=10`），v5 的 POI 库
  更新、别名/简称收录更全；v5 的 `address` 可能返回数组，代码做了双形态解析
- 请求带上**当前地图中心**（`location=lng,lat`，GCJ-02 正是高德要的坐标系），服务端按距离加权
  排序——"离得近的"排前面，这是官方 App 排序准的关键

**关于"为什么没有免 Key 的国内接口"——实测结论（2026-12 验证）：**

| 尝试的免 Key 接口 | 结果 |
|---|---|
| 高德网页版 `www/ditu.amap.com/service/poiInfo` | 返回阿里云滑块验证页（WAF），带 cookie、换 UA 都一样 |
| 百度 `map.baidu.com/su` | 200，但**只有文字没有坐标**，无法落点 |
| 百度 `map.baidu.com/?qt=s` | `need_recaptcha: true`，要求人机验证 |
| 腾讯旧 `apis.map.qq.com/jsapi` | `status 113 此功能未被授权` |
| 天地图 / 腾讯 / 百度的正规接口 | 全部需要 tk / key |
| Nominatim | 本机 curl 直接 `schannel: failed to receive handshake`，和手机上 `Connection reset` 一致 |
| **Photon** | **200 正常返回 GeoJSON** ← 所以留它做免 Key 兜底 |

结论：三家地图商的正经接口都要 Key，网页版内部接口都被风控挡住了，**"免 Key + 国内可达 + 带坐标"的公共接口并不存在**。
所以免 Key 模式只能靠境外 OSM；搜索全失败时会弹窗列出每一档的失败原因，并提供「去申请」（打开高德控制台）与「现在填 Key」两个入口。

搜索结果坐标在内部统一按 GCJ-02 存，推给 WebView 前再按当前底图换算：百度底图转 BD-09。
搜索是阻塞的 HTTPS 调用，跑在单线程 `Executor` 里，Activity 销毁时 `shutdownNow()`。

> 白嫖瓦片只适合本地原型，别做成对外分发的产品——瓦片服务有使用条款。

---

## 三、核心实现（对应文件）

| 文件 | 作用 |
|---|---|
| `MockService.kt` | **核心**。`HandlerThread` 每 100ms：摇杆位移 → 构造 `Location` → `setTestProviderLocation` 推给 gps / network |
| `OverlayController.kt` | `TYPE_APPLICATION_OVERLAY` 悬浮面板，纯代码构建，不依赖主题 |
| `JoystickView.kt` | 自定义摇杆，输出 `(angle, magnitude)`，angle=0 为正北 |
| `GoUtils.kt` | GCJ-02 / WGS-84 / BD-09 换算 |
| `MapPickerActivity.kt` | WebView 选点，`JavascriptInterface` 回传坐标；顶部搜索框 + 结果浮层 |
| `GeoSearch.kt` | 地点搜索：高德 v5（带地图中心距离加权）→ Photon → Nominatim 三级降级，统一输出 GCJ-02 |
| `Prefs.kt` | 本地存储；收藏点是 `Fav(name, lat, lng)`，JSON 序列化，兼容旧的 `lat,lng;…` 格式 |
| `MockUtils.kt` | app-op `android:mock_location` 授权检测、开发者选项检测、adb 提示 |
| `MainActivity.kt` | 牌头徽章 / 读数区 / 主按钮两态 / 速度分格 / 收藏台账；杂项入口收进「设置」对话框（Key / 收藏管理 / 自检 / 关于） |
| `res/values/themes.xml` | 方案 C 的颜色与形状令牌：全局 0 圆角、墨色状态栏、方角对话框 |
| `design/ui-03-hivis.html` | 方案 C 的设计原型（主界面 + 选点页并排），也是本次落地的依据 |

注入的核心 6 行：

```kotlin
lm.addTestProvider(provider, ...)          // 注册测试源
lm.setTestProviderEnabled(provider, true)
val loc = Location(provider)
loc.latitude = lat; loc.longitude = lng
loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()  // 不设会被判过期
lm.setTestProviderLocation(provider, loc)
```

---

## 四、几个坑（都已在代码里处理）

1. **坐标系**。地图上点的是 GCJ-02，`Location` 要 WGS-84。国内直接注入会偏移 50~500 米，
   必须 `gcj02ToWgs84()` 反算（迭代 3 次）。
2. **`elapsedRealtimeNanos`**。不设置的话部分系统会把这条位置当成陈旧数据丢弃。
3. **`extras["satellites"]` 恒为 0** 是很明显的特征，这里给了 10~14 的浮动值；
   accuracy、altitude 也做了自然抖动，避免出现「坐标小数位永远一模一样」。
4. **必须同时注入 gps 和 network**，只注 gps 会让双源交叉校验失败。
5. **停止时要 `removeTestProvider`**，否则定位会卡死在最后一个伪造点，用户会以为手机坏了。
6. **前台服务类型**必须声明 `foregroundServiceType="location"` 且 `startForeground` 传
   `FOREGROUND_SERVICE_TYPE_LOCATION`，Android 14 检查很严。
7. `startForegroundService` 启动后 5 秒内必须 `startForeground`，所以 `ACTION_STOP` 分支里
   也放到了第一行。

---

## 五、已知限制

- 只能改 `gps` / `network` 两个 Provider，**改不了基站、Wi-Fi 扫描结果**。
- 因此任何做了 **Wi-Fi BSSID 指纹比对 / 基站 CID 校验 / 双源交叉验证 / 不可能位移检测** 的 App
  都能把它识破：坐标说在杭州，周边 Wi-Fi 全是北京的 MAC，服务端一眼就看出来。
- `Location.isFromMockProvider()` 对任何 App 可读；`mock_location` app-op、
  `DEVELOPMENT_SETTINGS_ENABLED` 也都是公开可查的。
- 不支持模拟轨迹回放（线路播放）、GPX 导入导出、独立分身——那些是影梭完整版的功能。

---

## 六、使用边界

这套代码是**开发者工具**：做 LBS 功能联调（附近的人、围栏、打卡 SDK 自测）、
隐私保护、地图埋点验证都合理。

它**不适合**用来伪造考勤或任何需要向第三方证明「我真的在这里」的场景：
技术上会被上面那些指纹校验识破，法律与劳动关系层面代打卡也已被多次认定为严重违纪。
GPL-3.0 的开源项目改完再分发还要遵守对应的开源义务。
