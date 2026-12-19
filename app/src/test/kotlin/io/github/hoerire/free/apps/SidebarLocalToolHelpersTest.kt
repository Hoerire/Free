package io.github.hoerire.free.apps

import io.github.hoerire.free.log.ModuleLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Field
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolHelpers

/**
 * 宿主助手类单例的获取：静态单例字段、静态工厂与公开无参构造三级尝试，取不到时每个类只报一次。
 * 日志码经构造参数与 [ModuleLog.attach] 截获。
 */
class SidebarLocalToolHelpersTest {
    private class SingletonHolder {
        companion object {
            @JvmStatic
            var instance: Any? = SingletonHolder()
        }
    }

    private class FactoryHolder {
        companion object {
            @JvmStatic
            var instance: Any? = null

            @JvmStatic
            fun get(): FactoryHolder = FactoryHolder()
        }
    }

    private class ConstructibleHolder {
        companion object {
            @JvmStatic
            var instance: Any? = null
        }
    }

    private class ForeignHolder {
        companion object {
            @JvmStatic
            var instance: Any? = "text"
        }
    }

    private class BareHolder

    private val warns = ArrayList<String>()
    private val moduleCodes = ArrayList<String>()
    private val helpers = SidebarLocalToolHelpers(warn = { code, _ -> warns += code })
    private lateinit var sinkField: Field
    private var originalSink: Any? = null

    @Before
    fun captureModuleLog() {
        sinkField = ModuleLog::class.java.getDeclaredField("sink").apply { isAccessible = true }
        originalSink = sinkField.get(null)
        ModuleLog.attach { _, code, _ -> moduleCodes += code }
    }

    @After
    fun restoreModuleLog() {
        sinkField.set(null, originalSink)
    }

    @Test
    fun readsTheStaticSingletonField() {
        val helper = helpers.helperInstance(SingletonHolder::class.java, "instance")

        assertSame(SingletonHolder.instance, helper)
        assertTrue(warns.isEmpty())
    }

    @Test
    fun fallsBackToTheStaticFactoryWhenTheFieldIsEmpty() {
        val helper =
            helpers.helperInstance(
                FactoryHolder::class.java,
                singletonField = "instance",
                factoryMethod = "get",
            )

        assertSame(FactoryHolder::class.java, helper?.javaClass)
        assertTrue(warns.isEmpty())
    }

    @Test
    fun constructsOnlyWhenAllowedAndWritesTheSingletonBack() {
        assertNull(helpers.helperInstance(ConstructibleHolder::class.java, "instance"))
        assertNull(ConstructibleHolder.instance)

        val helper =
            helpers.helperInstance(
                ConstructibleHolder::class.java,
                singletonField = "instance",
                allowNoArgConstructor = true,
                writeSingletonOnConstruct = true,
            )

        assertSame(helper, ConstructibleHolder.instance)
        assertSame(helper, helpers.helperInstance(ConstructibleHolder::class.java, "instance"))
    }

    @Test
    fun rejectsASingletonOfAnotherType() {
        assertNull(helpers.helperInstance(ForeignHolder::class.java, "instance"))
        assertEquals("text", ForeignHolder.instance)
    }

    @Test
    fun reportsAMissingHelperOncePerClass() {
        assertNull(helpers.helperInstance(BareHolder::class.java, "instance"))
        assertNull(helpers.helperInstance(BareHolder::class.java, "instance"))

        assertEquals(1, warns.size)
        val code = warns.single()
        assertTrue(code, code.startsWith("SIDEBAR_HELPER_MISSING_BareHolder_static_methods["))
        assertTrue(code, code.contains("_static_fields[") && code.contains("_ctors[()]"))
        assertEquals(listOf(code), moduleCodes)
    }
}
