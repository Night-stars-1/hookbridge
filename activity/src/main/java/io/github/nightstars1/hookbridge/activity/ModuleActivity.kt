package io.github.nightstars1.hookbridge.activity

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle

/**
 * 模块 Activity 需要实现的接口；实现后同一个 Activity 既能在模块 App 中启动，也能在宿主中启动。
 *
 * 在宿主中启动前需调用 [ModuleActivities.register]。建议在自己的 `BaseActivity` 中实现本接口并转发 [delegate]：
 *
 * ```kotlin
 * abstract class BaseActivity : ComponentActivity(), ModuleActivity {
 *     override val moduleTheme get() = R.style.AppTheme   // AppCompatActivity 必须设置
 *
 *     override fun getClassLoader() = delegate.getClassLoader()
 *
 *     override fun onCreate(savedInstanceState: Bundle?) {
 *         delegate.onCreate(savedInstanceState)
 *         super.onCreate(savedInstanceState)
 *     }
 *
 *     override fun onConfigurationChanged(newConfig: Configuration) {
 *         delegate.onConfigurationChanged(newConfig)
 *         super.onConfigurationChanged(newConfig)
 *     }
 *
 *     override fun onRestoreInstanceState(savedInstanceState: Bundle) {
 *         delegate.onRestoreInstanceState(savedInstanceState)
 *         super.onRestoreInstanceState(savedInstanceState)
 *     }
 * }
 * ```
 */
interface ModuleActivity {

    class Delegate internal constructor(private val self: ModuleActivity) {

        private val activity get() = self as? Activity ?: error("ModuleActivity 必须由 Activity 实现")

        /** @see Activity.getClassLoader */
        fun getClassLoader(): ClassLoader = ModuleClassLoader.instance

        /** 必须在 `super.onCreate` 之前调用：注入模块资源并应用 [moduleTheme]。 */
        fun onCreate(savedInstanceState: Bundle?) {
            ModuleActivities.ensureResources(activity.resources)
            if (self.moduleTheme != -1) activity.setTheme(self.moduleTheme)
        }

        /** 配置变更后 Resources 可能被重建，重新注入模块资源。 */
        fun onConfigurationChanged(newConfig: Configuration) {
            ModuleActivities.injectResources(activity.resources)
        }

        /** 让 View 状态用模块 ClassLoader 反序列化。 */
        fun onRestoreInstanceState(savedInstanceState: Bundle) {
            savedInstanceState.getBundle("android:viewHierarchyState")?.classLoader = activity.classLoader
        }
    }

    val delegate: Delegate get() = Delegate(this)

    /** 在宿主中使用的主题；`-1` 表示不设置。继承 `AppCompatActivity` 时必须设置 AppCompat 主题，否则无法启动。 */
    val moduleTheme: Int get() = -1

    /**
     * 本 Activity 专用的占位 Activity 类名，必须在宿主清单中注册；留空则使用 [ModuleActivities.register] 时指定的占位 Activity。
     *
     * 读取时会用无参构造器临时创建一个实例，因此实现中不要有副作用。
     */
    val proxyClassName: String get() = ""
}
