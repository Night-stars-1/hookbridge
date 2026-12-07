# 代理只按 Class/Field 反射系统类，不反射本库自身成员；模块 Activity 由 Instrumentation 按清单外类名创建，需保留其无参构造器与类名。
-keepnames class * implements io.github.nightstars1.hookbridge.activity.ModuleActivity
-keepclassmembers class * implements io.github.nightstars1.hookbridge.activity.ModuleActivity {
    public <init>();
}
