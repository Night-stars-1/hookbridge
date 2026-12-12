# hookbridge

同一份 Hook 代码同时运行在 Zygisk 与 LSPosed 下：

- **Zygisk**：由 [ZygoteLoader](https://github.com/Night-stars-1/ZygoteLoader) 加载，用 [AndroidVMTools](https://github.com/Night-stars-1/AndroidVMTools) 改写 ArtMethod 入口。
- **LSPosed**：走 [libxposed API](https://github.com/libxposed/api) 101/102（现代 Xposed API）。

同一个 APK 可以同时具备两种入口，但同一时间只能以其中一种方式启用。

## 环境要求

| 项目 | 要求 |
|---|---|
| Android Gradle Plugin | 9.x（使用内置 Kotlin，无需 `kotlin-android` 插件） |
| JDK | 21（AndroidVMTools、ZygoteLoader 使用 Java 21 toolchain） |
| compileSdk / minSdk | 36 / 26 |
| Zygisk 模式 | Android SDK 中安装 NDK 与 CMake 3.22.1+（ZygoteLoader runtime 含原生代码） |
| LSPosed 模式 | 支持 libxposed API 101 及以上的 LSPosed |

## 需要引用的模块

全部发布在 Maven Central 上，只需 `google()` + `mavenCentral()`：

| 模块 | 坐标 | 仅 Zygisk | 仅 LSPosed | 两者都要 |
|---|---|:-:|:-:|:-:|
| hookbridge | `io.github.night-stars-1:hookbridge` | ✓ | ✓ | ✓ |
| AndroidVMTools | `io.github.night-stars-1:androidvmtools` | 自动 ¹ | 自动 ¹ | 自动 ¹ |
| ZygoteLoader 插件 | 插件 ID `io.github.night-stars-1.zygoteloader` | ✓ | | ✓ |
| ZygoteLoader runtime | `io.github.night-stars-1:zygoteloader-runtime` | 自动 ² | | 自动 ² |
| R8Annotations | `io.github.vova7878:R8Annotations` | ✓ ³ | | ✓ ³ |
| libxposed API | `io.github.libxposed:api:102.0.0`（`compileOnly`） | | ✓ | ✓ |
| KavaRef | `com.highcapable.kavaref:kavaref-core` | 可选 ⁴ | 可选 ⁴ | 可选 ⁴ |
| hookbridge-activity | `io.github.night-stars-1:hookbridge-activity` | 可选 ⁵ | 可选 ⁵ | 可选 ⁵ |

1. hookbridge 的传递依赖，不需要自己声明。LSPosed 模式运行时不会加载它。
2. 插件会自动给 app 加上同版本的 runtime，不需要自己声明。
3. 用于给 Zygisk 入口类加 `@DoNotShrink` / `@DoNotObfuscate`，也可以改写 ProGuard keep 规则代替。
4. 只有使用 `MemberResolver.hook` / `hookAll` 便捷扩展时才需要。
5. 需要在宿主中打开模块自己的 Activity（如设置界面）时才需要，见下文“在宿主中启动模块 Activity”。它不依赖 hookbridge 核心，也不依赖任何 Hook 框架。

## 1. settings.gradle.kts

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

include(":app")
```

## 2. app/build.gradle.kts

```kotlin
plugins {
    id("com.android.application")
    id("io.github.night-stars-1.zygoteloader") version "1.3.0"   // 仅 Zygisk
}

// 仅 Zygisk：Magisk 模块信息，assemble 时生成 build/outputs/magisk/<buildType>/<archiveName>.zip
zygisk {
    packages("com.example.target")                    // 要注入的包名
    id = "my_module"
    name = "My Module"
    author = "me"
    description = "..."
    entrypoint = "com.example.mymodule.Main"          // 见第 3 步
    archiveName = "my-module"
    hotInstall = true                                 // 可选，见下方「KernelSU 热安装」
}

android {
    namespace = "com.example.mymodule"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
}

dependencies {
    implementation("io.github.night-stars-1:hookbridge:1.1.0")
    implementation("io.github.night-stars-1:hookbridge-activity:1.1.0")  // 可选：在宿主中打开模块 Activity
    implementation("io.github.vova7878:R8Annotations:v1.0.1")      // 仅 Zygisk：保留入口类
    compileOnly("io.github.libxposed:api:102.0.0")                  // 仅 LSPosed：LSPosed 运行时提供，不打进 APK
}
```

### KernelSU 热安装

`hotInstall = true` 时 ZygoteLoader 往模块 ZIP 里加入 `customize.d/80-hot-install.sh`，在 KernelSU v3.3.2+（安装器导出 `KSU_HAS_HOT_INSTALL=true`）上按条件设置 `MODULE_HOT_INSTALL_REQUEST=true`：

- 模块已生效、未禁用，且新包的每个 `zygisk/*.so` 与已加载的逐字节相同：KernelSU 安装后立即替换模块目录，WebUI 和 `module.prop` 马上更新、不提示重启；重启目标应用即加载新 dex。
- 首次安装、模块已禁用或待删除、Zygisk 库有变化：照常重启后生效。Zygisk 只在开机时加载模块库，热安装换不掉已加载的那份。
- Magisk、APatch 及更早的 KernelSU 忽略该请求，行为不变。

模块自己的 `customize.d` 脚本排在其后执行（如 `95-*.sh`），需要强制重启时可再设置 `MODULE_HOT_INSTALL_REQUEST=false`。

hookbridge 自带的 `consumer-rules.pro` 会自动生效，开启混淆也不用另外写规则。

## 3. 入口

先把 Hook 逻辑写在一个两种模式共用的函数里：

```kotlin
object MyHooks {
    fun init(packageName: String, classLoader: ClassLoader) {
        if (packageName != "com.example.target") return  // 同一进程可能回调多次，必须按包名过滤
        // 在这里安装 Hook，写法见第 4 步
    }
}
```

### Zygisk 入口

ZygoteLoader 生成的代码会同时调用入口类的静态 `premain()` 和 `main()`，**两个方法都必须存在**：

```kotlin
@DoNotShrinkType
@DoNotObfuscateType
object Main {
    /** 进程专用化之前调用，此时可以用 ZygoteLoader.getModuleDir() 读取模块目录；不需要时留空。 */
    @JvmStatic @DoNotShrink @DoNotObfuscate
    fun premain() {}

    /** 进程专用化之后调用。每个进程只能调用一次 installZygisk。 */
    @JvmStatic @DoNotShrink @DoNotObfuscate
    fun main() {
        HookBridge.installZygisk(MyHooks::init)
    }
}
```

注解来自 `com.v7878.r8.annotations`。

### LSPosed 入口

```kotlin
class XposedEntry : HookBridgeXposedModule() {
    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        MyHooks.init(param.packageName, param.classLoader)
    }
}
```

如果要覆写 `onModuleLoaded`，第一行必须调用 `super.onModuleLoaded(param)`。如果你已有自己的 `XposedModule` 子类，不必改继承，在它的 `onModuleLoaded` 里调用 `XposedHookBridge.attach(this)` 即可。

另外在 `app/src/main/resources/META-INF/xposed/` 下放三个文件：

```
java_init.list   com.example.mymodule.XposedEntry
module.prop      minApiVersion=101
                 targetApiVersion=102
                 staticScope=true
scope.list       com.example.target
```

LSPosed 管理器里显示的模块名取自 `AndroidManifest.xml` 的 `android:label`，描述取自 `android:description`。LSPosed 模式下 APK 必须作为应用安装，所以 release 包要配置签名。

## 4. 安装 Hook

两种写法在 Zygisk 和 LSPosed 下行为一致。

**拦截链写法**：需要 try/finally、要控制原方法是否执行时用这种。

```kotlin
method.intercept { chain ->
    val text = chain.arg(0) as String          // 参数下标不含 this
    val self = chain.thisObject                // 静态方法为 null
    if (text.isEmpty()) return@intercept null  // 不调用 proceed 就是跳过原方法
    chain.proceed(arrayOf("改过的$text"))       // 用新参数调用；chain.proceed() 则用原参数
}
```

**before/after 写法**：

```kotlin
method.hook {
    before {
        args[0] = "x"            // 修改参数
        // result = 123          // 给 result 赋值：跳过原方法，也不执行 after
    }
    after {
        val self = instance      // 静态方法访问 instance 会抛异常
        result = result ?: "默认"
    }
}
```

**KavaRef 写法**（需要依赖 `kavaref-core`）：

```kotlin
Foo::class.resolve().firstMethod { name = "bar" }.hook { ... }
Foo::class.resolve().method { name = "baz" }.hookAll { ... }
```

## 其他 API

| API | 说明 |
|---|---|
| `HookBridge.framework` | 当前是 `ZYGISK` 还是 `XPOSED`；尚未初始化时为 `null`，比如模块自己的界面进程 |
| `HookDeoptimizer.deoptimize(m)` | 让 `m` 回到解释执行。调用方把被 Hook 的方法内联、导致 Hook 不生效时用 |
| `HookDeoptimizer.deoptimizeDeclaredExecutables(cls)` | 对 `cls` 的全部方法和构造器去优化；已 Hook 的方法会自动跳过 |

## 行为约定

- **安装时机：** 必须在 `installZygisk` 或 `HookBridgeXposedModule.onModuleLoaded` 之后才能安装 Hook，否则抛 `IllegalStateException`。
- **拦截器自身抛异常：** 按 libxposed 的 `PROTECTIVE` 模式处理。如果还没调用 `proceed`，记一条 `HookBridge` 日志后照常执行原方法；如果已经调用过，返回原方法的结果，或原样抛出原方法的异常。所以宿主不会因此崩溃，调试时要看 logcat。
- **原方法抛异常：** before/after 写法不会执行 `after`。需要 finally 语义时用 `intercept`。
- **`proceed(args)` 之后读参数：** Zygisk 下 `chain.arg(i)` 读到的是新参数，LSPosed 下仍是原参数，不要依赖这个差异。Zygisk 下会先检查引用参数的类型再写回调用帧。

## 在宿主中启动模块 Activity（hookbridge-activity）

宿主清单里没有声明模块的 Activity，直接 `startActivity` 会被系统拒绝。这个可选模块借用宿主一个已注册的 Activity 作为占位，完成启动流程：

1. **`startActivity` 时替换目标：** 代理 `IActivityManager` / `IActivityTaskManager`，目标是模块 Activity 时改为启动占位 Activity，原 Intent 放进 extra。
2. **系统校验通过后还原：** `ActivityThread.mH` 的回调在 `LAUNCH_ACTIVITY`（API ≤ 27）或 `EXECUTE_TRANSACTION`（API 28+）里把 Intent 换回原 Intent。
3. **创建模块 Activity：** 包装后的 `Instrumentation` 在宿主 ClassLoader 找不到模块类时用模块 ClassLoader 创建，并在 `onCreate` 前把模块资源注入 `Resources`。

```kotlin
implementation("io.github.night-stars-1:hookbridge-activity:1.1.0")
```

**0. 修改模块资源的 package ID（必须）**

模块 APK 和宿主 APK 默认都用 `0x7f` 作为资源 package ID。`addAssetPath` 把模块 APK 加到宿主的 `AssetManager` 之后，两边的资源 ID 会落在同一区间：模块里的 `R.drawable.xxx`、`R.string.xxx` 可能解析成宿主的同号资源，或者直接找不到。具体表现是图标、颜色、字符串、主题显示错乱，或者抛 `Resources.NotFoundException`。

在模块的 `app/build.gradle.kts` 里给资源换一个不冲突的 package ID：

```kotlin
android {
    androidResources.additionalParameters += listOf("--allow-reserved-package-id", "--package-id", "0x15")
}
```

- **取值范围：** `0x02`–`0x7e` 之间任选，不要和宿主、其他同时注入宿主的模块撞号。`0x01` 是系统框架，`0x7f` 是应用默认值。小于 `0x7f` 的值属于 aapt2 的保留区间，所以要同时加 `--allow-reserved-package-id`。
- **作用范围：** 只影响本模块 APK 自己的资源。依赖库（AndroidX、Material 等）的资源会合并进模块，一起使用这个 ID。
- **单独运行模块 App 不受影响：** 模块作为普通 App 运行时（如 LSPosed 管理器里打开设置界面），只有自己一个包，换 ID 不影响使用。

**1. 进入宿主时配置一次**（Hook 入口里、安装其他 Hook 之前）：

```kotlin
ModuleActivities.init(
    ModuleActivities.Config(
        // 宿主进程能读取的模块 APK 路径。LSPosed 下用 moduleApplicationInfo.sourceDir；
        // Zygisk 下宿主无权读取 /data/app 中的模块 APK，需由安装脚本复制到宿主私有目录
        moduleApkPath = { apkPath },
        // 用一个模块独有的资源判断是否已注入
        isResourcesReady = { res -> runCatching { res.getResourceName(R.style.AppTheme) }.isSuccess },
        // 可选：任意 Activity（含宿主自己的）onCreate 前同步回调
        beforeActivityCreate = { activity -> },
    )
)
```

**2. 宿主 Application 创建后注册**，指定宿主清单中已有的占位 Activity（不指定则用宿主启动 Activity）：

```kotlin
context.registerModuleAppActivities(Class.forName("com.host.SomeActivity", false, context.classLoader))
```

**3. 模块 Activity 实现 `ModuleActivity` 并转发 `delegate`**，示例见 `ModuleActivity` 的 KDoc。继承 `AppCompatActivity` 时必须覆写 `moduleTheme` 设置 AppCompat 主题。之后正常调用 `startActivity(Intent(context, SettingActivity::class.java))` 即可。

其他 API：

| API | 说明 |
|---|---|
| `Context/Resources.injectModuleAppResources()` | 在宿主 Context 上使用模块资源（弹窗、View）前调用；失败只记日志 |
| `ModuleActivities.ensureResources(res)` | 同上，失败时抛异常 |
| `ModuleActivities.installInstrumentation()` | 宿主自己替换了 `Instrumentation`（插件化框架）后再次调用，重新包装 |
| `ModuleClassLoader.excludeHostClasses(...)` | 指定始终从宿主加载的类 |

注意：
- 每个进程只需要注册成功一次，失败会记日志并返回 `false`，下次调用会重试。
- 改写的都是系统私有字段，依赖 Android 9 到 16 的实现；新系统版本需要重新核对。

## 从源码引入（修改 hookbridge 或 AndroidVMTools 时）

需要边改库边调试时，可以把仓库作为 git 子模块，用 `includeBuild` 替换 Maven 依赖，改动立即生效：

```sh
git submodule add https://github.com/Night-stars-1/hookbridge.git hookbridge
git submodule add https://github.com/Night-stars-1/AndroidVMTools.git AndroidVMTools
```

```kotlin
// settings.gradle.kts
include(":hookbridge")
includeBuild("AndroidVMTools") {
    dependencySubstitution {
        substitute(module("io.github.night-stars-1:androidvmtools")).using(project(":"))
    }
}

// app/build.gradle.kts
implementation(project(":hookbridge"))
```

作为子项目时，`hookbridge/build.gradle.kts` 会读取你项目的版本目录，需要提供以下条目：`plugins.android-library`、`plugins.maven-publish`（`com.vanniktech.maven.publish`），以及 `libraries.androidvmtools`、`libxposed-api`、`kavaref-core`。具体内容见本仓库的 `gradle/libs.versions.toml`。

## 发布

推送 `v*` tag（例如 `v1.0.1`）后，GitHub Actions 会签名并发布到 Maven Central，版本号取自 tag。需要在仓库 secrets 中配置 `MAVEN_CENTRAL_USERNAME`、`MAVEN_CENTRAL_PASSWORD`、`SIGNING_IN_MEMORY_KEY`。

本地验证：`git clone --recursive` 后运行 `./gradlew publishToMavenLocal`，产物位于 `~/.m2/repository/io/github/night-stars-1/hookbridge/`。

## 许可证

MIT
