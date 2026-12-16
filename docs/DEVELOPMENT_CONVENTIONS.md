# OpenLeaf 代码注释与模块拆分约定

本文规定新增和修改项目自有源码时，如何写中文注释、选择模块，以及标明文件职责。它补充 `AGENTS.md` 与 `DEVELOPMENT_WORKFLOW.md`，不替代测试、构建或设备验收要求。

## 中文注释要求

新增源码使用中文注释；修改已有源码时，为新增的逻辑以及被实质改动的逻辑补齐中文说明。注释必须说明代码的用途和必要背景，不能只把函数名或代码逐字翻译成中文。

- 每个新增源码文件都在文件顶部标明文件名、所属模块和职责。Java 使用 Javadoc，Kotlin 使用 KDoc，TypeScript/JavaScript 使用 JSDoc 或等效的块注释。
- 每个新增的类、组件、模块导出或对外接口，都用中文说明它解决的问题、主要输入输出和职责边界。
- 对公开方法、关键字段和状态说明其语义、单位、允许范围、空值含义及调用约束；适用项才需写，不要为不存在的约束编造说明。
- 对算法、业务规则、边界条件、异常处理、线程切换、生命周期、持久化兼容和 Android 版本差异等不易从代码直接看出的行为，写清原因和处理方式。
- 测试文件也遵守文件头和测试意图的中文说明；断言和样例数据保持清晰、可读。
- 不要求给每个显而易见的括号、赋值或简单 UI 属性重复写注释。第三方代码、生成代码和 vendored 文件不纳入翻译或补注释范围。

文件头示例：

```ts
/**
 * 文件名：BookList.tsx
 * 所属模块：React Native / 书库界面
 * 文件职责：展示书籍列表，并把用户操作交给书库业务逻辑处理。
 */
```

```java
/**
 * 文件名：ReadingPositionPolicy.java
 * 所属模块：Android / reader.core
 * 文件职责：定义阅读位置恢复的纯业务规则，不访问 Android UI 或文件系统。
 */
```

## 模块选择与边界

先沿用项目已有模块和真源，再决定新文件放置位置。一个文件应围绕一个明确职责；同一功能的界面、业务规则、平台适配和测试按边界拆分，避免把互不相关的逻辑塞进大组件、Activity 或工具类。已有代码集中在某个目录，不构成继续扩大混合职责的理由；也不要为了满足本规范而无必要地搬动历史文件或改变包名、路由、桥接契约。

| 模块 | 主要位置 | 应承担的职责 |
| --- | --- | --- |
| React Native 页面 | `rn-shell/src/screens/` | 页面组合、页面级交互和导航接线 |
| React Native 通用组件 | `rn-shell/src/components/` | 可复用的展示与交互组件，不承载跨页面业务流程 |
| React Native 业务逻辑 | `rn-shell/src/` 现有逻辑模块；复杂的新功能可建功能子目录 | 可由测试独立验证的书库、发现、媒体等逻辑 |
| RN 原生接口 | `rn-shell/src/specs/`、`rn-shell/src/native.ts` | TypeScript 侧原生模块契约与调用适配 |
| Android 纯业务逻辑 | `app/src/main/java/org/openleaf/reader/core/` | 不依赖 Android UI 的策略、解析、状态和领域规则 |
| Android 平台与功能实现 | `app/src/main/java/org/openleaf/reader/` 及其现有子包 | 阅读器、媒体、导入、备份、系统 API 和功能入口；新增复杂功能按职责放入清晰的功能子包 |
| Android 应用装配 | `app/src/main/java/org/openleaf/reader/application/` | 服务注册和应用级依赖装配 |
| 原生桥接 | `OpenLeafNativeModule.kt`、`OpenLeafNativePackage.kt` 与 RN `specs/` | RN 与 Android 之间明确、稳定且可测试的接口 |
| 测试 | `core-tests/`、`rn-shell/__tests__/`、Android 对应测试目录 | 分别验证纯业务规则、RN 契约/逻辑和 Android 行为 |

功能归属以现有职责为准：书库、发现、媒体和个人页由 React Native 实现；阅读器、导入、备份及 Android 系统能力由原生层实现。需要跨层协作时，保持 RN 契约、Kotlin/Java 桥接和底层实现的边界清楚，不把平台对象或 UI 状态泄漏到纯业务模块。

## 文件清单

每次新增或实质修改代码时，在任务说明、变更说明或交付记录中列出涉及的源码文件。按模块逐项写明准确文件名、作用和本次改动；若文件之间存在调用或依赖关系，一并说明。这份清单是快速审查入口，源码文件头仍需独立标明本文件职责。

| 模块 | 文件名 | 文件作用 | 本次改动 |
| --- | --- | --- | --- |
| React Native / 书库 | `rn-shell/src/screens/ShelfScreen.tsx` | 书库页面与用户交互 | 说明本次具体变更 |
| Android / 纯业务规则 | `app/src/main/java/org/openleaf/reader/core/ExamplePolicy.java` | 封装可独立测试的业务策略 | 说明本次具体变更 |
| 测试 | `core-tests/ExamplePolicyTest.java` | 验证策略边界和回归场景 | 说明本次具体变更 |

以上文件仅为格式示例；实际清单只列当次真正新增或修改的文件。
