# 生成式界面组件依赖架构对照

2026-12-03。两张图分别刻画上游 open-intelligent-ui 的 Web 技术栈与 PaperButterfly 当前的双轨技术栈（OpenUI 预算卡 + 原生 Widget 回退）。箭头方向为「上层依赖下层」；同色块表示同一技术层级。组件与版本均来自实际 `package.json`、源码目录与工程文件。

## 一、上游 open-intelligent-ui：组件依赖架构

![上游组件依赖架构](../assets/gen-arch/upstream-architecture.png)

<details><summary>Mermaid 源码</summary>

```mermaid
flowchart TB
    subgraph APP["应用层（Next.js 16 App Router，src/app）"]
        direction TB
        CHAT["聊天页 page.tsx<br/>AgentInterface + 欢迎页/示例提示"]
        API["API 路由<br/>/api/chat · /api/wiki<br/>/api/image-search · /api/street-route"]
        GALLERY["/gallery 设计预览 · /preview 基准截图<br/>/clash · /chess 教练子应用"]
    end

    subgraph EXT["应用扩展层（src/lib，library.extend）"]
        direction TB
        LIBEXT["library.ts<br/>注册应用专属组件与动作"]
        SI["SearchImage<br/>照片检索组件"]
        MAP["MapView + MapMarker<br/>MapLibre GL 地图/路线"]
        CLIP["@CopyToClipboard 动作"]
        PROMPT["prompt-options.ts<br/>规则 + 16 个手写范例程序"]
        BENCH["scripts/bench<br/>24 条语料 · 解析校验 · 双宽双主题截图"]
        DEMO["demo-data.ts<br/>get_orders/get_tickets/get_traffic 数据工具"]
    end

    subgraph OUI["OpenUI 组件库层（npm，纯 DOM / React 19）"]
        direction TB
        IUL["@openuidev/intelligent-ui-library@0.0.3<br/>约 45 个组件 + 59 个 @functions 注册"]
        RC["@openuidev/react-components@0.0.5<br/>基础原语视觉实现"]
        COMPONENTS["布局 Col/Row/Grid/Card/Carousel/Popover<br/>文本 Title/Text/Markdown/Code/Math/Quote<br/>输入 Button/Input/Select/Slider/Checkbox/DatePicker/Form<br/>媒体 Image/Icon/Table/Chart 六型/Svg/HtmlView/Flashcard"]
    end

    subgraph RT["OpenUI 运行时层（1.x，框架无关 + Web 渲染）"]
        direction TB
        RL["@openuidev/react-lang@1.2<br/>Renderer · 流式解析 · 响应式 store · 动作/Query 上下文"]
        LC["@openuidev/lang-core@1.2<br/>解析器 · 求值器 · 59 个 @functions · 状态/动作/Query 引擎 · 系统提示生成"]
        CLOUD["lang-core/cloud（可选）<br/>Gateway 输出校验与自动纠错"]
    end

    subgraph WEB["Web 平台与第三方依赖层"]
        direction TB
        DOM["react-dom 19 · Next.js 16"]
        RADIX["Radix UI 套件（14 个 primitives）<br/>select/slider/checkbox/tabs/tooltip…"]
        D3["d3-scale · d3-shape · d3-selection（图表）"]
        KATEX["KaTeX + remark-math + rehype-katex（数学）"]
        MD["react-markdown + remark-gfm（富文本）"]
        MAPLIBRE["maplibre-gl@6（WebGL 地图）"]
        LUCIDE["lucide-react · goober · date-fns<br/>tanstack-table · floating-ui · syntax-highlighter"]
    end

    subgraph SVC["外部服务层（仅服务端调用，带缓存）"]
        direction TB
        MODEL["OpenAI 兼容模型 / Gateway<br/>默认 gpt-6.1-sol，可接本地模型服务"]
        WIKI["Wikipedia + Wikimedia Commons（照片）"]
        OSRM["OSRM 公共演示服（街道几何）"]
    end

    APP --> EXT
    CHAT --> LIBEXT
    API --> MODEL
    LIBEXT --> IUL
    SI --> WIKI
    MAP --> MAPLIBRE
    MAP --> OSRM
    IUL --> RC
    IUL --> RL
    RC --> COMPONENTS
    RL --> LC
    RL -. 可选 .-> CLOUD
    CLOUD --> MODEL
    RC --> WEB
    COMPONENTS --> RADIX
    COMPONENTS --> D3
    COMPONENTS --> KATEX
    COMPONENTS --> MD
    COMPONENTS --> LUCIDE
    RL --> DOM
    PROMPT --> IUL
    BENCH --> RL
    DEMO --> LC

    classDef appCls fill:#e8f0fe,stroke:#4285f4,color:#101013
    classDef extCls fill:#e6f4ea,stroke:#34a853,color:#101013
    classDef ouiCls fill:#fef7e0,stroke:#f9ab00,color:#101013
    classDef rtCls fill:#f3e8fd,stroke:#a142f4,color:#101013
    classDef webCls fill:#fce8e6,stroke:#ea4335,color:#101013
    classDef svcCls fill:#e0f7fa,stroke:#00838f,color:#101013
    class CHAT,API,GALLERY appCls
    class LIBEXT,SI,MAP,CLIP,PROMPT,BENCH,DEMO extCls
    class IUL,RC,COMPONENTS ouiCls
    class RL,LC,CLOUD rtCls
    class DOM,RADIX,D3,KATEX,MD,MAPLIBRE,LUCIDE webCls
    class MODEL,WIKI,OSRM svcCls
```

</details>

**读图要点**

- 整条链建立在 `react-dom` 之上：组件库 peer 依赖强制要求 DOM，Radix/d3/KaTeX/MapLibre 全是 Web 库，这是它无法直接装进 React Native 的根本原因。
- 智能的核心在两层：`lang-core` 提供解析、59 个函数与状态引擎（框架无关）；`intelligent-ui-library` 提供模型可编排的组件面（纯 DOM）。
- 可靠性依赖 Gateway 云端纠错（`lang-core/cloud`），使用直连模型端点时该环节缺失，输出按原样渲染。
- 媒体能力由服务端 API 路由承接：照片走 Wikipedia、路线走 OSRM，App 不直连这些服务。

## 二、PaperButterfly 当前：组件依赖架构（双轨）

![PaperButterfly 组件依赖架构](../assets/gen-arch/paperbutterfly-architecture.png)

<details><summary>Mermaid 源码</summary>

```mermaid
flowchart TB
    subgraph HOST["原生宿主层（双端各自实现）"]
        direction TB
        IOSHOST["iOS：SwiftUI 聊天列表<br/>GenerativeUIBudgetCard（UIViewRepresentable）<br/>RCTReactNativeFactory 内嵌 RN 根 · onLayout 测高桥"]
        ANDHOST["Android：Compose LazyColumn<br/>MarkdownBlock 渲染（当前无 RN 宿主）"]
        CTRL["ChatSessionController / DirectTurnExecutor<br/>开关门控 · 提示注入 · 分片装配 · 动作权限 allowedTools"]
    end

    subgraph PROTO["回复协议层（PaperButterflyCore，Swift/Kotlin 双实现）"]
        direction TB
        STREAM["GenerativeReplyStream<br/>openui-lang 围栏增量拆块 · 8KB/8 卡上限"]
        BLOCKS["GenerativeReply blocks[]<br/>markdown / openui(surface) / fallback 有序块 + 文字快照"]
        WIDGET["ChatWidget v1：comparison · calculator<br/>ChatDashboard v2：metrics · trend · form · flowchart · tabs · profile · image_cards"]
    end

    subgraph RN["React Native 渲染轨（仅 4 个只读组件，iOS 生效）"]
        direction TB
        BUDGETTSX["budget.tsx BudgetSurface<br/>Renderer + 校验门 + 测高/失败桥"]
        VENDOR["vendor/appless/cupertino.tsx（186 行，移植自 AppLess）<br/>Card · TextContent · StatTiles · PieChart"]
        CONTRACT["budgetContract.ts<br/>手写 budgetPrompt（单范例）· AST/白名单/深度校验<br/>拒绝 state/query/mutation/action"]
        CATALOG["budgetCatalog.ts（zod 契约，4 组件）"]
    end

    subgraph RUNTIME["锁定的 OpenUI 0.1.x 运行时（带本地补丁）"]
        direction TB
        RL01["@openuidev/react-lang@0.1.5<br/>Renderer（补丁：RN 流式崩溃循环修复 · 去除 DOM spinner）"]
        LC01["@openuidev/lang-core@0.1.2<br/>解析器 · 基础求值（无 59 函数 · 无 Query 引擎）"]
    end

    subgraph RNPLAT["RN 平台依赖层（Expo 54 / RN 0.81.5）"]
        direction TB
        EXPO["Expo 54.0.36 · React Native 0.81.5 · Hermes<br/>Fabric 新架构"]
        SVG["react-native-svg@15（手绘饼图）"]
        LUC["lucide-react-native（wallet/user 两图标）"]
        WEBVIEW["react-native-webview@13.15（已装，地图场景待用）"]
        ZOD["zod 4 · React 19"]
    end

    subgraph NATIVE["原生 Widget 轨（双端对等，模型 JSON 围栏）"]
        direction TB
        SWIFTW["SwiftUI：ChatWidgetCard · ChatDashboardCard<br/>ChatFlowchartCard"]
        KOMPOSE["Compose：ChatWidgetCard · ChatDashboardCard<br/>ChatFlowchartCard · MarkdownBlockParser"]
        EXPR["受限表达式引擎（add/sub/mul/div）<br/>计算器本地重算"]
    end

    subgraph BUILD["构建与资源层"]
        direction TB
        ESBUILD["esbuild → generative-ui-contract.js（JSCore 校验）"]
        HERMES["expo export:embed --bytecode<br/>→ generative-ui.jsbundle 随包分发"]
        NATIVEBUILD["CocoaPods + XcodeGen（iOS）<br/>AGP/Gradle（Android，升级里程碑 0 待完成）"]
    end

    subgraph MODEL["模型层（用户自带直连，无云端纠错）"]
        direction TB
        ANY["任意 OpenAI 兼容端点与模型<br/>门控已取消：开关开启即发同一目录"]
        FALLBACK["校验失败 → 原位文字摘要回退<br/>无 Gateway、无自动修复"]
    end

    HOST --> PROTO
    CTRL --> STREAM
    IOSHOST --> BUDGETTSX
    BUDGETTSX --> VENDOR
    BUDGETTSX --> CONTRACT
    CONTRACT --> CATALOG
    BUDGETTSX --> RL01
    RL01 --> LC01
    VENDOR --> SVG
    VENDOR --> LUC
    RL01 --> EXPO
    EXPO --> RNPLAT
    ANDHOST --> KOMPOSE
    IOSHOST --> SWIFTW
    PROTO --> NATIVE
    WIDGET --> SWIFTW
    WIDGET --> KOMPOSE
    WIDGET --> EXPR
    ESBUILD --> CONTRACT
    HERMES --> BUDGETTSX
    NATIVEBUILD --> HERMES
    NATIVEBUILD --> IOSHOST
    NATIVEBUILD --> ANDHOST
    ANY --> CTRL
    STREAM --> FALLBACK

    classDef hostCls fill:#e8f0fe,stroke:#4285f4,color:#101013
    classDef protoCls fill:#e0f7fa,stroke:#00838f,color:#101013
    classDef rnCls fill:#fef7e0,stroke:#f9ab00,color:#101013
    classDef rtCls fill:#f3e8fd,stroke:#a142f4,color:#101013
    classDef platCls fill:#fce8e6,stroke:#ea4335,color:#101013
    classDef natCls fill:#e6f4ea,stroke:#34a853,color:#101013
    classDef buildCls fill:#eceff1,stroke:#607d8b,color:#101013
    classDef modelCls fill:#fff8e1,stroke:#f9a825,color:#101013
    class IOSHOST,ANDHOST,CTRL hostCls
    class STREAM,BLOCKS,WIDGET protoCls
    class BUDGETTSX,VENDOR,CONTRACT,CATALOG rnCls
    class RL01,LC01 rtCls
    class EXPO,SVG,LUC,WEBVIEW,ZOD platCls
    class SWIFTW,KOMPOSE,EXPR natCls
    class ESBUILD,HERMES,NATIVEBUILD buildCls
    class ANY,FALLBACK modelCls
```

</details>

**读图要点**

- 当前是**双轨结构**：新轨（OpenUI/RN）只有 4 个只读组件且仅 iOS 有宿主；旧轨（原生 Widget）双端对等，承担 comparison/calculator/dashboard/flowchart/profile 等全部既有卡片。
- 运行时比上游落后一个大代际：0.1.x 没有 59 个 `@functions`、没有 Query/Mutation 引擎，且 react-lang 打着本地 dist 补丁；1.x 的原生 RN 导出是后续升级的落点。
- 安全策略内化在 `budgetContract.ts`：组件白名单、AST 调用数/深度/字面量限制、显式拒绝状态与动作，替代了上游的云端纠错。
- 模型层完全去中心化：没有 Gateway/Wikipedia/OSRM 这类服务端，媒体只能走端内已有的博查搜图等宿主能力。
- 构建链是独有负担：JS 契约经 esbuild 进 JSCore 做端内校验，RN 界面经 Hermes 字节码随包分发，再由双端原生工程承载。

## 三、两张图的层级对照速查

| 层级 | 上游 open-intelligent-ui | PaperButterfly 现状 | 差距性质 |
| --- | --- | --- | --- |
| 组件面 | 主聊天生成规格注册 55 项，含图表六型、地图、数学及沙箱视图 | RN 轨 4 个只读 + 原生 Widget 轨 7 类 JSON 卡 | [完整组件范围与交付缺口](../features/F_10_message-cards.md#完整组件范围与交付缺口) |
| 运行时 | lang-core/react-lang 1.2，59 函数 + Query + 纠错入口 | 0.1.2/0.1.5，基础求值 + 本地补丁 | 代际差距 |
| 状态交互 | $variables 全响应式、表单、动作闭环 | 显式关闭 state/action，卡片只读 | 能力缺口 |
| 渲染目标 | 浏览器 DOM（react-dom） | 原生 RN（iOS）+ SwiftUI/Compose 双轨 | 平台路径不同 |
| 媒体/地图 | SearchImage 服务端检索 + MapLibre/OSRM | 无（webview 已装待用，搜图走宿主博查） | 服务依赖缺口 |
| 可靠性 | Gateway 云端校验纠错 + benchmark 闭环 | 端内 AST 白名单 fail-closed，无 benchmark | 策略不同 |
| 模型 | 云端前沿模型或任意兼容端点 | 任意兼容端点（门控已取消），质量不做承诺 | 已对齐准入，质量待验 |
| 分发 | 一个 Next.js 应用 | 双端原生包内嵌 Hermes bundle + 原生渲染 | 工程税 |
