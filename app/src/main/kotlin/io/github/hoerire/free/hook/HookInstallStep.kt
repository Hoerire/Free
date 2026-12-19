package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog

/**
 * 安装项的统一执行入口：[installStep] 原样执行安装块；安装块抛出异常时只记录失败码与异常，不向外抛出。
 *
 * 不经此入口的安装项一旦在安装阶段抛出异常，异常会沿安装器的 `install()` 外抛：
 * 同一安装器内其后的安装项全部不安装，日志里也没有对应的失败码可查。
 *
 * 取舍：
 * - 形态取 `inline` 函数，不取安装项列表或包装类。安装块保持原有书写形式
 *   （先构造再安装、多行实参、块前注释），列表化要求逐项改写并调整控制流；
 *   `inline` 把安装块原位展开，不增加对象分配，栈轨迹与就地书写 `try` 一致。
 * - 捕获范围取 [Throwable]。安装阶段的异常既有反射查找失败与 [LinkageError]，
 *   也有挂钩注册、目标方法抛出的运行时异常，按类型逐个列举必然遗漏；
 *   该范围与既有 `runCatching` 包裹的安装项一致。
 * - 失败只经 [ModuleLog.warn] 输出。`warn` 不受「诊断模式」开关影响，
 *   安装阶段并入 `InstallReport` 的失败汇总，失败码即汇总行里的项目名；成功路径不产生日志。
 * - 已自带 `runCatching` 的安装项不再套用本入口，同一次失败只保留一条记录。
 *   自带 `try` 的安装函数只处理反射查找失败，挂钩注册抛出的其它异常仍会外抛，
 *   因此这类函数的调用点照常经本入口执行；函数内已处理的异常不会再次抛出，同一次失败同样只记录一次。
 *
 * 失败码沿用既有命名：安装器前缀、安装项、`_FAILED` 或 `_INSTALL_FAILED`，与安装项自身的诊断码相互区分。
 */
internal inline fun installStep(failureCode: String, block: () -> Unit) {
    try {
        block()
    } catch (caught: Throwable) {
        ModuleLog.warn(failureCode, caught)
    }
}
