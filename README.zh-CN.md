# GotoSource

[English](README.md) | **简体中文**

> 一个把 **Go to Declaration** 和 **Go to Implementation** 重定向到工作区源码、而不是反编译 jar 的 IntelliJ IDEA 插件。

解决「IDEA 里 Ctrl+点击总是跳到 jar 里的反编译类，而不是同工作区里的源码」的问题。

---

## 解决什么问题

同一个 IDEA 窗口里挂着多个 Java 项目 / module，A 依赖 B。按住 `Ctrl` 点击 B 里的类或方法时，IDEA 往往跳到本地仓库里的 **B 的 jar**（反编译后的 class），而不是 B 的源码。

原因有两个：

1. 引用解析按 classpath 顺序进行，jar 排在源码模块前面；
2. 「跳到实现」只在当前 project scope 里搜索。

这个插件在中间插一层：**只要工作区里存在同名全限定类的源码，就重定向过去**，并且不要求依赖的 jar 版本与源码版本一致。

## 功能

| 操作 | 行为 |
| --- | --- |
| `Ctrl+点击` / `Ctrl+B` | 优先跳工作区源码：目标来自 jar 或编译产物时，重定向到**任意打开窗口**里源码的对应类 / 方法 / 字段 |
| `Ctrl+Alt+B` / `Ctrl+Alt+点击` / 行号栏图标 | 跨依赖版本直接跳工作区实现方法，不要求调用方与实现方依赖同一个 jar 版本 |

其他行为：

- 成员按「全限定类名 + 擦除后的方法签名」匹配，不依赖 PSI 继承关系，因此 jar 与源码版本不一致也能命中；
- 两个快捷键都搜索当前 IDE 里**所有打开的窗口**，当前工程优先，跳转仍然优先源码、其次 jar；
- 结果按窗口分组：窗口名是不可选的表头，上下键和回车始终落在目标上；
- 同一份源码被两个窗口同时看到时（例如 lib 目录既嵌在某个工程里、又单独开了一个窗口）两个窗口都会列出来：两行指向同一个文件，选哪个就是决定跳到哪个窗口；
- 只有一个目标时直接跳；目标在另一个窗口时会自动把那个窗口提到前面；
- 引用本身就在源码里时不接管，所以 `Ctrl+B` 落在调用上仍然是「打开 usages 列表」；
- 找不到源码时回退原生行为，不影响正常跳转；
- 每次接管都可按 debug 级别追踪（声明、实现搜索都按窗口逐行记录），便于排查。

## 兼容性

| 项 | 值 |
| --- | --- |
| IDE | IntelliJ IDEA 2025.1（build 251）及以上，无上限 |
| IDE 版本类型 | Community / Ultimate 均可（需要内置 Java 插件） |
| 字节码 | Java 21（class major 65） |
| 语言 | 仅 Java（不处理 Kotlin） |

## 安装

**从 Marketplace（推荐）**

Settings → Plugins → 搜索 `GotoSource` → Install。

> 首次上架仍在审核中。通过审核前请使用下面的本地文件方式安装。

**从本地文件**

```bash
./gradlew buildPlugin
# 产物：build/distributions/goto-source-<version>.zip
```

Settings → Plugins → 齿轮 → Install Plugin from Disk，选择上面的 zip，重启 IDEA。

## 构建

要求 JDK 21 及以上，因为字节码目标跟随 2025.1 的平台语言级别（本项目默认复用 IDEA 自带的 JBR，可在 `gradle.properties` 的 `org.gradle.java.home` 中修改）。

```bash
./gradlew buildPlugin        # 构建分发包
./gradlew runIde             # 启动沙箱 IDE 调试
./gradlew verifyPlugin       # 同时校验本机 IDEA 与最低支持版本
```

编译 SDK 由 `gradle.properties` 的 `platformVersion` 决定（当前 `2025.1.7.2`）。它刻意取**最低支持分支的最新补丁版**：编译通过即证明插件用到的每个 API 在最低支持的 IDE 上都存在，`since-build` 因此是验证过的事实而非猜测。目标字节码固定为 Java 21（2025.1 的平台语言级别），用 `options.release = 21` 约束，避免误用更高版本的 JDK API。

## 验证是否生效

诊断日志走 **debug** 级别，正式使用时零开销：每次跳转一行，另加搜索的按窗口汇总。在
**Help → Diagnostic Tools → Debug Log Settings** 里加上 `com.piper.gotosource` 即可打开，然后 grep：

```bash
grep "com.piper.gotosource" "$HOME/Library/Logs/JetBrains/IntelliJIdea<version>/idea.log" | tail -20
```

一次实现跳转大概长这样：

```
#com.piper.gotosource.search.ImplementationSearch - GotoSource implementation com.acme.api.OrderService -> 2 target(s) in 2 window(s) [live: 1; library: 1]
#com.piper.gotosource.navigation.SourceNavigationHandler - GotoSource: 2 target(s) in 2 window(s), showing the chooser
```

声明跳转写的是同一形状的行，日志前缀换成 `DeclarationSearch`。按窗口的汇总行是排查「某个窗口被忽略」时最该看的：它列出这次问了哪些窗口、每个窗口贡献了几个源码副本。

## 实现原理

插件做两件事：注册一个扩展点、替换两个 action。

| 机制 | 作用 |
| --- | --- |
| 替换 `GotoDeclaration` / `GotoImplementation` action | 自己搜、自己导航，保留原生键位与菜单位置；只有 action 才能在跳转前弹选择框 |
| `com.intellij.gotoDeclarationHandler` | 声明跳转的兜底：结果优先级高于标准引用解析，不进 action 的路径也能把「跳 jar」改到最近的源码 |

**为什么声明跳转也要替换 action**：`gotoDeclarationHandler` 的结果后面一定跟着一次立即跳转，没法在那里弹按窗口分组的选择框。扩展点仍然注册着，用来兜住不经过 action 的路径（例如 Ctrl+点击的某些调用链），并且只在引用指向 jar 时接管；引用本身就在源码里的情况一律交回平台。

**为什么实现跳转不用扩展点**：`definitionsScopedSearch` / `classInheritorsSearch` 作用于全局继承搜索，结构视图、Find Usages、调用层级都会受影响，副作用太大；而且平台还有 `acceptImplementationForReference` 校验，跨版本时会把「父方法来自另一个 jar 版本」的实现直接过滤掉。所以改为在 `plugin.xml` 里用同 id + `overrides="true"` 替换 `GotoImplementation`。

**跨版本匹配**：不依赖 PSI 继承关系。不同 jar 版本里的同名接口在 PSI 里是两个不同对象，插件统一用「FQCN + 方法擦除签名」匹配。

**实现搜索顺序（每个窗口各自独立判断）**：

1. 按 FQCN 找所有同名接口源码副本，逐个以其自身工程的 scope 搜实现；
2. 尝试 `XxxService` → `XxxServiceImpl` 命名约定，接口源码不在工作区时也有效。

这两步**按窗口分别判定**，不是全局一次定胜负：常见情况是一个窗口里有接口源码、另一个窗口里只有实现，如果让先成功的窗口把其他窗口的搜索一起取消，后者的实现就永远看不到。去重同样只在单个窗口内进行，所以同一份文件被两个窗口看到时会保留两行——跳转落到的窗口不同，这正是用户要选的东西。

这两步之后**刻意不再有兜底**。按方法名做全窗口文本扫描是插件里最慢的一步，而且容易误判；两步都落空时直接交给原生 action，落到 jar 上——也就是下面顺序里的第 3 步。

**搜索范围**：当前 IDE 进程里**所有打开的窗口**。每次跳转都现读 `ProjectManager.getOpenProjects()`，不做任何缓存，所以开关窗口后下一次跳转立即生效。

| 顺序 | 位置 | 例子 |
| --- | --- | --- |
| 1 | 当前窗口的源码 | 按下快捷键的那个工程 |
| 2 | 其他打开窗口的源码 | 并排打开的另一个仓库 |
| 3 | jar 包 | 哪里都没有源码：走原生 action |

`Ctrl+点击`、`Ctrl+B`、`Ctrl+Alt+B` 都走这个顺序。

**导航**（两个快捷键共用）：1 个目标直接跳；多个目标弹出按窗口分组的列表（表头会被上下键跳过，每行右侧用灰字标出所在 module）；找不到回退原生 action。目标在别的窗口时会自动把那个窗口提到前面。

声明跳转主流程（`GotoSourceDeclarationAction`，Ctrl+点击 / Ctrl+B）：

1. 从光标元素向上逐层 `resolve()`（最多 15 层），只接受 `PsiClass` / `PsiMethod` / `PsiField`；
2. 目标必须位于 `PsiCompiledFile`（即来自 jar 或编译产物），源码里的元素不处理——所以 `Ctrl+B` 落在调用上仍然是 usages 列表；
3. 取所在类的全限定名，在**所有打开窗口**里查找同名源码类；
4. 把成员按擦除签名映射到每个源码类上（映射失败则退化为类本身）；一个窗口直接跳，多个窗口弹分组选择框，都没有就交回平台。

实现跳转主流程（`GotoSourceImplementationAction`）：解析光标处的声明（含行号栏图标场景）→ `ImplementationSearch` 按上述顺序搜索 → 导航。

两个流程都包在 `ReadAction` 中，索引未就绪时静默放弃，不抛异常。

## 打开的是普通目录时

如果窗口是用 `File → Open` 打开的一个目录（例如 `live/`，下面 9 个各自带 `pom.xml` 的独立工程都没有导入），IDEA 只会把它建成 content root，**不会自动把子目录标成 source root**。此时类索引是空的：`Ctrl+N` 搜不到这些类，`JavaPsiFacade.findClass` 也返回 `null`。

插件对此做了三级处理，从便宜到贵：

| 查找方式 | 条件 | 代价 |
| --- | --- | --- |
| 类索引 `JavaPsiFacade.findClasses` | 目录已标为 source root / 已导入 module | 无 |
| 短名索引 `PsiShortNamesCache.getClassesByName` | 上一步落空时启用，基于 stub，不解析任何文件 | 一次索引查询 |
| 文件名索引 + PSI 解析 | 两个索引都落空时启用，按简单类名找 `Xxx.java`，再逐类比对全限定名 | 一次文件名查询 + 一次解析 |

命中兜底时日志会写一条：

```
GotoSource: <FQCN> was resolved through the file name index, the project has no source root
```

看到这条说明插件能用，但 `Ctrl+N` 之类的原生功能仍然是残的。一次性修好：右键 `live` 根目录 → **Mark Directory as → Sources Root**（整个目录树一次覆盖，比逐个导入 9 个 Maven 工程快），之后所有查找走类索引的快路径。

注意「跳到实现」依赖继承索引，不是文件名索引能替代的：目录未标 source root 时，跨文件的 `implements` / `extends` 解析本身不可靠，请先按上面的方式把源码标成 source root。

## 已知限制

- **只按全限定名匹配，不校验版本**：这是设计目标（jar 1.0 也能跳源码 1.2），但 API 已删改时会静默退化为跳类；
- 方法签名使用**简单类名**比对，`java.util.Date` 与 `java.sql.Date` 这类同名不同类型理论上会冲突，靠「多候选即放弃」兜底；
- 泛型参数统一按 `T` 处理，重载方法存在错配可能；
- 只覆盖同一个 IDE 进程内的窗口：两个独立的 IDE 进程互相看不见，各自有独立的 `ProjectManager`；
- **单窗口打开容器目录、子工程未导入为 module 时**：类索引为空（`Ctrl+N` 同样搜不到），声明跳转会退到文件名索引兜底，实现跳转需要真实的 source root，见上一节；
- 不处理 Kotlin。

## License

[Apache License 2.0](LICENSE)
