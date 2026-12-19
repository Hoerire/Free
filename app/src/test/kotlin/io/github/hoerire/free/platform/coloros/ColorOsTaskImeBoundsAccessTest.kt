package io.github.hoerire.free.platform.coloros

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import io.github.hoerire.free.platform.coloros.core.ColorOsTaskImeBoundsAccess

class ColorOsTaskImeBoundsAccessTest {
    @Test
    fun `每次读取都取任务当下的输入法边界`() {
        val firstExtension = ImeTaskExtension(ImeBounds())
        val secondExtension = ImeTaskExtension(ImeBounds())
        val access = access()

        assertSame(firstExtension.bounds, access.get(taskWith(firstExtension)))
        assertSame(secondExtension.bounds, access.get(taskWith(secondExtension)))

        firstExtension.bounds = ImeBounds()
        assertSame(firstExtension.bounds, access.get(taskWith(firstExtension)))

        firstExtension.bounds = null
        assertNull(access.get(taskWith(firstExtension)))
    }

    @Test
    fun `缺失包装或扩展时不会残留上一次结果`() {
        val access = access()
        assertNull(access.get(Task(null)))
        assertNull(access.get(Task(TaskWrapperImpl(null))))
    }

    @Test
    fun `原访问器的失败按原样抛出`() {
        val failure = IllegalStateException("IME bounds unavailable")
        val access = access()
        try {
            access.get(taskWith(ImeTaskExtension(null, failure)))
            throw AssertionError("expected accessor failure")
        } catch (thrown: IllegalStateException) {
            assertSame(failure, thrown)
        }
    }

    @Test(expected = NoSuchMethodException::class)
    fun `边界类型不符时在安装钩子前就拒绝`() {
        ColorOsTaskImeBoundsAccess(
            Task::class.java,
            ImeTaskExtension::class.java,
            String::class.java,
        )
    }

    private fun access() = ColorOsTaskImeBoundsAccess(
        Task::class.java,
        ImeTaskExtension::class.java,
        ImeBounds::class.java,
    )

    private fun taskWith(extension: TaskExtension) = Task(TaskWrapperImpl(extension))

    private class ImeBounds

    private interface TaskExtension

    private class ImeTaskExtension(
        var bounds: ImeBounds?,
        private val failure: RuntimeException? = null,
    ) : TaskExtension {
        @Suppress("unused")
        fun getFlexibleTaskPosAfterIme(): ImeBounds? {
            failure?.let { throw it }
            return bounds
        }
    }

    private interface TaskWrapper {
        fun getExtImpl(): TaskExtension?
    }

    private class TaskWrapperImpl(private val extension: TaskExtension?) : TaskWrapper {
        override fun getExtImpl(): TaskExtension? = extension
    }

    private class Task(private val wrapper: TaskWrapper?) {
        @Suppress("unused")
        fun getWrapper(): TaskWrapper? = wrapper
    }
}
