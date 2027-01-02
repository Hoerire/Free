package io.github.hoerire.free.platform.coloros.launcher

import io.github.hoerire.free.dex.DexBridge
import io.github.hoerire.free.dex.DexOpcodes
import io.github.hoerire.free.dex.MethodData
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 仅触发当前 RecentsView 自己的重新绑定。既不缓存/重播旧列表，也不失效共享 RecentsModel。 */
internal class RecentsViewRefresh private constructor(
    private val reload: Method,
    private val model: Field,
    private val valid: Method,
    private val changeId: Field,
) {
    /** true 仅表示已请求本 View 重载；实际绑定仍在 applyLoadPlan 入口核对最新名单。 */
    fun refresh(view: Any): Boolean {
        val old = changeId.getInt(view)
        val owner = model.get(view) ?: return false
        if (valid.invoke(owner, old) == false) {
            reload.invoke(view)
            return true
        }
        // 只有当前 ROM 的同一模型也明确回答「无效」，才暂借此代号；不改变模型或代号生成器。
        if (valid.invoke(owner, INVALID) != false || changeId.getInt(view) != old) return false
        changeId.setInt(view, INVALID)
        try {
            reload.invoke(view)
        } finally {
            if (changeId.getInt(view) == INVALID) changeId.setInt(view, old)
        }
        return true
    }

    companion object {
        private const val INVALID = -1
        private const val MODEL = "com.android.quickstep.RecentsModel"

        /** 只认桌面构造器里同一寄存器的 const/4 -1 → iput mTaskListChangeId，不推测其它魔数。 */
        private fun initializesInvalid(constructor: MethodData, id: String): Boolean {
            val body = constructor.definitionOrNull() ?: return false
            val data = body.dex.data
            val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val incoming = header.getShort(body.codeOff + 2).toInt()
            val self = header.getShort(body.codeOff).toInt() - incoming
            if (incoming < 1 || self !in 1..15) return false
            var offset = body.codeOff + 16
            for (op in constructor.opCodes) {
                if (offset >= data.size || (data[offset].toInt() and 0xff) != op) return false
                if (op == 0x12 && offset + 5 < data.size) {
                    val value = data[offset + 1].toInt()
                    val register = data[offset + 3].toInt() and 15
                    if ((value shr 4) == INVALID && (value and 15) == register && register < self &&
                        data[offset + 2].toInt() == 0x59 && ((data[offset + 3].toInt() and 255) ushr 4) == self
                    ) {
                        val index = (data[offset + 4].toInt() and 255) or ((data[offset + 5].toInt() and 255) shl 8)
                        if (body.dex.fieldDescriptor(index) == id) return true
                    }
                }
                offset += DexOpcodes.WIDTH[op] * 2
            }
            return false
        }

        /** 限定标准 Quickstep 契约；没有 DEX 读/校验/取新列表/回写证据就仅在自然装载时过滤。 */
        fun resolve(bridge: DexBridge, view: Class<*>): RecentsViewRefresh? {
            val names = verifiedFields(bridge, view.name) ?: return null
            val holder = view.getDeclaredField(names.first).apply { isAccessible = true }
            val token = view.getDeclaredField(names.second).apply { isAccessible = true }
            if (holder.type.name != MODEL || token.type != Int::class.javaPrimitiveType ||
                !Modifier.isPrivate(token.modifiers) || Modifier.isStatic(token.modifiers) || Modifier.isFinal(token.modifiers)
            ) return null
            return RecentsViewRefresh(
                view.getDeclaredMethod("reloadIfNeeded").apply { isAccessible = true },
                holder,
                holder.type.getMethod("isTaskListValid", Int::class.javaPrimitiveType),
                token,
            )
        }

        internal fun verifiedFields(bridge: DexBridge, viewName: String): Pair<String, String>? {
            val owner = bridge.getClassData(viewName) ?: return null
            val method = owner.methods.singleOrNull {
                it.name == "reloadIfNeeded" && !it.isStatic && it.paramCount == 0 && it.returnTypeName == "void"
            } ?: return null
            val id = owner.fields.singleOrNull {
                it.name == "mTaskListChangeId" && it.typeName == "int" && Modifier.isPrivate(it.modifiers) &&
                    !it.isStatic && !Modifier.isFinal(it.modifiers)
            } ?: return null
            val model = owner.fields.singleOrNull { it.typeName == MODEL && !it.isStatic } ?: return null
            if (owner.methods.none { it.name == "<init>" && initializesInvalid(it, id.descriptor) }) return null
            if (!verifiedReload(method, id.descriptor, model.descriptor)) return null
            return model.name to id.name
        }

        /** 仅接受直线 Quickstep 模板。偏移单位为 16 位 code unit；其它寄存器布局或分支直接降级。 */
        private fun verifiedReload(method: MethodData, id: String, model: String): Boolean {
            val body = method.definitionOrNull() ?: return false
            val data = ByteBuffer.wrap(body.dex.data).order(ByteOrder.LITTLE_ENDIAN)
            val base = body.codeOff
            val self = data.getShort(base).toInt() - 1 // 无参实例方法，唯一入参 p0 = this
            val size = data.getInt(base + 12)
            if (self !in 2..15 || data.getShort(base + 2).toInt() != 1 || data.getShort(base + 4).toInt() < 2 ||
                data.getShort(base + 6).toInt() != 0 || size !in 19..24 || base + 16 + size * 2 > data.limit()
            ) return false
            fun word(at: Int) = data.getShort(base + 16 + at * 2).toInt() and 0xffff
            fun local(at: Int) = (word(at) ushr 8) and 15
            fun field(at: Int, op: Int, descriptor: String) =
                (word(at) and 255) == op && (word(at) ushr 12) == self && local(at) < self &&
                    body.dex.fieldDescriptor(word(at + 1)) == descriptor
            fun call(at: Int, signature: String, receiver: Int, argument: Int) =
                word(at) == 0x206e && word(at + 2) == (receiver or (argument shl 4)) && receiver != argument &&
                    body.dex.methodDescriptor(word(at + 1)) == "Lcom/android/quickstep/RecentsModel;->" + signature

            // iget-object this.model; iget this.id; invoke-virtual {model,id}; move-result vX; if-nez vX, :return
            if (!field(0, 0x54, model) || !field(2, 0x52, id) || !call(4, "isTaskListValid(I)Z", local(0), local(2))) {
                return false
            }
            val result = word(7) ushr 8
            if ((word(7) and 255) != 0x0a || result >= self || word(8) != ((result shl 8) or 0x39) ||
                8 + word(9).toShort().toInt() != size - 1 || word(size - 1) != 0x0e
            ) return false
            // 未命中时只能重读同一 model，取 Consumer（字段或局部构造），不能有其它分支或覆盖 this/model。
            var at = 10
            val receiver = if (field(at, 0x54, model)) {
                at += 2
                local(10)
            } else {
                if (local(0) == result) return false
                local(0)
            }
            val callback = local(at)
            if (callback >= self || callback == receiver) return false
            when (size - 7 - at) {
                2 -> if ((word(at) and 255) != 0x54 || (word(at) ushr 12) != self ||
                    body.dex.fieldTypeDescriptor(word(at + 1)) != "Ljava/util/function/Consumer;"
                ) return false
                5 -> if (word(at) != ((callback shl 8) or 0x22) || word(at + 2) != 0x2070 ||
                    word(at + 4) != (callback or (self shl 4)) ||
                    body.dex.methodDescriptor(word(at + 3)) !=
                    body.dex.type(word(at + 1)) + "-><init>(" + body.classDef.descriptor + ")V"
                ) return false
                else -> return false
            }
            // invoke-virtual {model,consumer}; move-result vY; iput vY,this.id; :return
            val load = size - 7
            return call(load, "getTasks(Ljava/util/function/Consumer;)I", receiver, callback) &&
                field(load + 4, 0x59, id) && word(load + 3) == ((local(load + 4) shl 8) or 0x0a)
        }
    }
}
