package io.github.nightstars1.hookbridge.activity

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Bundle
import android.os.Handler
import android.os.Message
import android.util.Log
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap

/**
 * 在宿主进程中启动模块自己的 Activity，宿主清单无需声明。
 *
 * 流程：
 * 1. `startActivity` 经代理后的 `IActivityManager` / `IActivityTaskManager`：目标是模块 Activity 时，
 *    改为启动宿主清单中已注册的占位 Activity，原 Intent 放进 extra；
 * 2. 系统校验通过后，`ActivityThread.mH` 的回调在 `LAUNCH_ACTIVITY` / `EXECUTE_TRANSACTION` 中把 Intent 换回原 Intent；
 * 3. 包装后的 `Instrumentation` 在宿主 ClassLoader 找不到模块类时用模块 ClassLoader 创建 Activity，
 *    并在 `onCreate` 前把模块资源注入其 `Resources`。
 *
 * 模块 Activity 需实现 [ModuleActivity] 并转发其 [ModuleActivity.Delegate]。
 * 不依赖任何 Hook 框架，Zygisk 与 LSPosed 下都可使用。
 */
object ModuleActivities {
    internal const val TAG = "HookBridge"

    /**
     * 模块 APK 必须用非 `0x7f` 的资源 package ID 构建（`androidResources.additionalParameters +=
     * listOf("--allow-reserved-package-id", "--package-id", "0x15")`），否则注入宿主后与宿主资源 ID 冲突。
     *
     * @param moduleApkPath 模块 APK 路径，用于 `AssetManager.addAssetPath` 注入模块资源
     * @param isResourcesReady 判断 [Resources] 是否已能读取模块资源，通常读取一个模块独有的资源 ID
     * @param beforeActivityCreate 任意 Activity（含宿主自己的）进入 `onCreate` 之前的回调，在宿主原始 `callActivityOnCreate` 之前同步执行
     */
    class Config(
        val moduleApkPath: () -> String,
        val isResourcesReady: (Resources) -> Boolean,
        val beforeActivityCreate: ((Activity) -> Unit)? = null,
    )

    @Volatile
    internal var config: Config? = null
        private set

    /** 本库所在 DEX 的 ClassLoader，即模块 ClassLoader。 */
    internal val moduleClassLoader: ClassLoader = ModuleActivities::class.java.classLoader!!

    private val proxyIntentKey = "${ModuleActivities::class.java.name}.PROXY_INTENT"

    @Volatile
    private var hostPackageName = ""

    @Volatile
    private var proxyClassName = ""

    private var registered = false

    /** 设置模块相关配置；可重复调用，后一次覆盖前一次。未调用时资源注入为空操作（视为不在宿主中）。 */
    @JvmStatic
    fun init(config: Config) {
        this.config = config
    }

    /**
     * 安装 Activity 代理，每个进程只需成功一次，之后的调用直接返回 `true`。
     *
     * @param proxy 宿主清单中已注册的占位 Activity；为 `null` 时使用宿主的启动 Activity
     * @return 是否已安装；失败时记录日志并返回 `false`，下次调用会重试
     */
    @JvmStatic
    @Synchronized
    fun register(context: Context, proxy: Class<*>? = null): Boolean {
        if (registered) return true
        return try {
            val proxyName = proxy?.name ?: launcherActivity(context)
                ?: error("宿主 ${context.packageName} 没有启动 Activity，必须显式指定占位 Activity")
            val proxyClass = Class.forName(proxyName, false, context.classLoader)
            require(Activity::class.java.isAssignableFrom(proxyClass)) { "$proxyName 不是 Activity" }
            hostPackageName = context.packageName
            proxyClassName = proxyName
            val activityThread = installInstrumentation()
            wrapHandlerCallback(activityThread)
            wrapActivityManagers()
            registered = true
            true
        } catch (th: Throwable) {
            Log.e(TAG, "安装模块 Activity 代理失败", th)
            false
        }
    }

    /**
     * 用模块的包装替换 `ActivityThread.mInstrumentation`，已包装时不重复包装。
     *
     * 宿主自己替换 Instrumentation 时（如插件化框架），在其替换之后再次调用即可。
     * @return 当前 `ActivityThread`
     */
    @JvmStatic
    fun installInstrumentation(): Any {
        val thread = currentActivityThread()
        val current = instrumentationField.get(thread) as Instrumentation
        if (current !is ModuleInstrumentation) instrumentationField.set(thread, ModuleInstrumentation(current))
        return thread
    }

    /**
     * 确保 [resources] 能读取模块资源，必要时注入模块 APK；失败时抛出异常。
     *
     * 同一个 [Resources] 的底层实现可能被系统替换，因此每次都先检查再决定是否注入。
     */
    @JvmStatic
    fun ensureResources(resources: Resources) {
        val config = config ?: return
        synchronized(resources) {
            ensureModuleResource(
                isReadable = { config.isResourcesReady(resources) },
                attach = { addAssetPath(resources.assets, config.moduleApkPath()) },
            )
        }
    }

    /** 同 [ensureResources]，失败时只记录日志。 */
    @JvmStatic
    fun injectResources(resources: Resources) {
        runCatching { ensureResources(resources) }
            .onFailure { Log.e(TAG, "注入模块资源失败: $resources", it) }
    }

    /** [className] 是否是由模块 ClassLoader 定义的 Activity。 */
    internal fun moduleActivityClass(className: String): Class<*>? =
        runCatching { Class.forName(className, false, moduleClassLoader) }.getOrNull()
            ?.takeIf { it.classLoader === moduleClassLoader && Activity::class.java.isAssignableFrom(it) }

    internal fun isModuleActivity(activity: Activity) = activity.javaClass.classLoader === moduleClassLoader

    internal fun currentApplication(): Application? =
        runCatching { currentApplicationMethod.invoke(null) as? Application }.getOrNull()

    /** 把启动模块 Activity 的 Intent 改写为启动占位 Activity。 */
    internal fun redirectStartActivity(args: Array<Any?>) {
        val index = args.indexOfFirst { it is Intent }
        if (index < 0) return
        val intent = args[index] as Intent
        val component = intent.component ?: return
        if (component.packageName != hostPackageName) return
        val moduleClass = moduleActivityClass(component.className) ?: return
        args[index] = Intent()
            .setClassName(component.packageName, proxyFor(moduleClass))
            .putExtra(proxyIntentKey, intent)
    }

    /** 在 `ActivityThread.mH` 处理启动消息前，把占位 Intent 换回原 Intent。 */
    internal fun restoreLaunchIntent(msg: Message) {
        when (msg.what) {
            LAUNCH_ACTIVITY -> {
                val record = msg.obj ?: return
                val field = findField(record.javaClass, "intent") ?: return
                val real = unwrap(field.get(record) as? Intent ?: return) ?: return
                field.set(record, real)
            }

            EXECUTE_TRANSACTION -> {
                val transaction = msg.obj ?: return
                val callbacks = getCallbacksMethod?.invoke(transaction) as? List<*> ?: return
                for (item in callbacks) {
                    if (item == null || !item.javaClass.name.contains("LaunchActivityItem")) continue
                    val field = findField(item.javaClass, "mIntent") ?: continue
                    val real = unwrap(field.get(item) as? Intent ?: continue) ?: continue
                    launchingActivity(transaction)?.let { record ->
                        findField(record.javaClass, "intent")?.set(record, real)
                    }
                    field.set(item, real)
                }
            }
        }
    }

    private fun unwrap(intent: Intent): Intent? {
        (intentExtrasField.get(intent) as? Bundle)?.classLoader = currentApplication()?.classLoader
        if (!intent.hasExtra(proxyIntentKey)) return null
        @Suppress("DEPRECATION")
        return intent.getParcelableExtra(proxyIntentKey)
    }

    /** 模块 Activity 可通过 [ModuleActivity.proxyClassName] 指定自己的占位 Activity。 */
    private fun proxyFor(moduleClass: Class<*>): String {
        if (!ModuleActivity::class.java.isAssignableFrom(moduleClass)) return proxyClassName
        val own = runCatching {
            (moduleClass.getDeclaredConstructor().newInstance() as ModuleActivity).proxyClassName
        }.getOrNull()
        val hostLoader = currentApplication()?.classLoader
        val exists = !own.isNullOrEmpty() && hostLoader != null &&
            runCatching { Class.forName(own, false, hostLoader) }.isSuccess
        return if (exists) own!! else proxyClassName
    }

    private fun launcherActivity(context: Context): String? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return launch.component?.className
            ?: context.packageManager.queryIntentActivities(launch, 0).firstOrNull()?.activityInfo?.name
    }

    private fun wrapHandlerCallback(activityThread: Any) {
        val handler = findField(activityThreadClass, "mH")?.get(activityThread) as? Handler
            ?: error("ActivityThread.mH 不存在")
        val callbackField = findField(Handler::class.java, "mCallback") ?: error("Handler.mCallback 不存在")
        val current = callbackField.get(handler) as? Handler.Callback
        if (current !is ProxyHandlerCallback) callbackField.set(handler, ProxyHandlerCallback(current))
    }

    private fun wrapActivityManagers() {
        val singletonClass = Class.forName("android.util.Singleton")
        val instanceField = findField(singletonClass, "mInstance") ?: error("Singleton.mInstance 不存在")
        val getMethod = singletonClass.getDeclaredMethod("get").apply { isAccessible = true }

        fun wrap(singleton: Any?, iface: Class<*>) {
            singleton ?: return
            val base = getMethod.invoke(singleton) ?: return
            if (Proxy.isProxyClass(base.javaClass) && Proxy.getInvocationHandler(base) is ActivityManagerHandler) return
            instanceField.set(singleton, Proxy.newProxyInstance(moduleClassLoader, arrayOf(iface), ActivityManagerHandler(base)))
        }

        val amSingleton = staticField("android.app.ActivityManager", "IActivityManagerSingleton")
            ?: staticField("android.app.ActivityManagerNative", "gDefault")
        wrap(amSingleton, Class.forName("android.app.IActivityManager"))
        // Android 10+ 由 ActivityTaskManager 负责 startActivity
        wrap(staticField("android.app.ActivityTaskManager", "IActivityTaskManagerSingleton"),
            runCatching { Class.forName("android.app.IActivityTaskManager") }.getOrNull() ?: return)
    }

    private fun launchingActivity(transaction: Any): Any? = runCatching {
        val token = transaction.javaClass.getMethod("getActivityToken").invoke(transaction)
        val thread = currentActivityThread()
        activityThreadClass.getDeclaredMethod("getLaunchingActivity", android.os.IBinder::class.java)
            .apply { isAccessible = true }
            .invoke(thread, token)
    }.getOrNull()

    private fun currentActivityThread(): Any =
        activityThreadClass.getDeclaredMethod("currentActivityThread").apply { isAccessible = true }.invoke(null)
            ?: error("ActivityThread 尚未创建")

    private fun addAssetPath(assets: AssetManager, path: String): Int {
        check(File(path).let { it.isFile && it.canRead() }) { "无法读取模块资源 APK：$path" }
        val cookie = addAssetPathMethod.invoke(assets, path) as? Int ?: 0
        if (cookie > 0) Log.i(TAG, "已加载模块资源: cookie=$cookie AssetManager@${System.identityHashCode(assets)}")
        return cookie
    }

    private fun staticField(className: String, name: String): Any? = runCatching {
        findField(Class.forName(className), name)?.get(null)
    }.getOrNull()

    private val fieldCache = ConcurrentHashMap<String, Field>()

    /** 在 [type] 及其父类中查找字段，找到的结果按类缓存（`mH` 回调每条消息都会用到）。 */
    private fun findField(type: Class<*>, name: String): Field? {
        val key = "${System.identityHashCode(type)}:${type.name}#$name"
        fieldCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                fieldCache[key] = field
                return field
            }
            current = current.superclass
        }
        return null
    }

    private const val LAUNCH_ACTIVITY = 100
    private const val EXECUTE_TRANSACTION = 159

    private val activityThreadClass by lazy { Class.forName("android.app.ActivityThread") }
    private val instrumentationField by lazy {
        findField(activityThreadClass, "mInstrumentation") ?: error("ActivityThread.mInstrumentation 不存在")
    }
    private val currentApplicationMethod by lazy {
        activityThreadClass.getDeclaredMethod("currentApplication").apply { isAccessible = true }
    }
    private val intentExtrasField by lazy { findField(Intent::class.java, "mExtras")!! }
    private val getCallbacksMethod: Method? by lazy {
        runCatching { Class.forName("android.app.servertransaction.ClientTransaction").getMethod("getCallbacks") }.getOrNull()
    }
    private val addAssetPathMethod by lazy {
        AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java).apply { isAccessible = true }
    }
}

/** 安装模块 Activity 代理，见 [ModuleActivities.register]。 */
fun Context.registerModuleAppActivities(proxy: Class<*>? = null): Boolean = ModuleActivities.register(this, proxy)

/** 向当前 Context 的 Resources 注入模块资源，失败只记录日志。 */
fun Context.injectModuleAppResources() {
    ModuleActivities.injectResources(resources)
}

/** 向当前 Resources 注入模块资源，失败只记录日志。 */
fun Resources.injectModuleAppResources() {
    ModuleActivities.injectResources(this)
}

private class ProxyHandlerCallback(private val base: Handler.Callback?) : Handler.Callback {
    override fun handleMessage(msg: Message): Boolean {
        runCatching { ModuleActivities.restoreLaunchIntent(msg) }
            .onFailure { Log.e(ModuleActivities.TAG, "还原模块 Activity Intent 失败", it) }
        return base?.handleMessage(msg) ?: false
    }
}

private class ActivityManagerHandler(private val base: Any) : InvocationHandler {
    override fun invoke(proxy: Any?, method: Method, args: Array<Any?>?): Any? {
        if (method.name == "startActivity" && args != null) {
            runCatching { ModuleActivities.redirectStartActivity(args) }
                .onFailure { Log.e(ModuleActivities.TAG, "改写模块 Activity 启动 Intent 失败", it) }
        }
        return try {
            method.invoke(base, *(args ?: emptyArray()))
        } catch (e: InvocationTargetException) {
            // 原样抛出原接口异常（如 SecurityException），而不是 UndeclaredThrowableException
            throw e.targetException
        }
    }
}
