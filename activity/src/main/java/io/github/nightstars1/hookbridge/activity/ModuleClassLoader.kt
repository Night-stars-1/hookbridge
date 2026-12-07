package io.github.nightstars1.hookbridge.activity

import java.util.Collections

/**
 * 模块 Activity 使用的 [ClassLoader]：先从模块加载，找不到再交给宿主。
 *
 * 宿主 Activity 状态恢复、Fragment 反射等场景会用 Activity 的 ClassLoader 加载宿主类，
 * 这时只用模块 ClassLoader 会 `ClassNotFoundException`。
 */
class ModuleClassLoader private constructor() : ClassLoader(ModuleActivities.moduleClassLoader) {

    companion object {
        /** 当前进程的单例 */
        @JvmStatic
        val instance: ModuleClassLoader by lazy { ModuleClassLoader() }

        private val hostClasses = Collections.synchronizedSet(mutableSetOf("androidx.lifecycle.ReportFragment"))
        private val moduleClasses = Collections.synchronizedSet(mutableSetOf<String>())

        /** 这些类始终用宿主 ClassLoader 加载（模块与宿主都有同名类且必须与宿主共享时）。 */
        @JvmStatic
        fun excludeHostClasses(vararg names: String) {
            hostClasses.addAll(names)
        }

        /** 这些类始终用模块 ClassLoader 加载。 */
        @JvmStatic
        fun excludeModuleClasses(vararg names: String) {
            moduleClasses.addAll(names)
        }
    }

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        val module = ModuleActivities.moduleClassLoader
        val host = ModuleActivities.currentApplication()?.classLoader ?: return super.loadClass(name, resolve)
        if (name in hostClasses) return host.loadClass(name)
        if (name in moduleClasses) return module.loadClass(name)
        return try {
            module.loadClass(name)
        } catch (_: ClassNotFoundException) {
            host.loadClass(name)
        }
    }
}
