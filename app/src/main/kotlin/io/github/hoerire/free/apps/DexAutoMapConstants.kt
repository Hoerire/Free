package io.github.hoerire.free.apps

/**
 * 「更多」面板（[PanelAutoMap]）与侧边栏（[SidebarAutoMap]）的 APK/dex 结构解析共用常量表。
 *
 * 两边解析的是同一套 dex 格式与侧边栏 EntryBean Parcel 结构，分别复制则调整时需改多处；
 * 统一收口到这里，调整上限、描述符或字段语义时只需改一处（纯 JVM，可在单测中校验）。
 */
internal object DexAutoMapConstants {
    /** 单个 APK 允许读入的全部 dex 字节上限。 */
    const val MAX_DEX_BYTES = 128 * 1024 * 1024

    /** 每个 APK 最多读取的 classes*.dex 数量。 */
    const val MAX_DEX_FILES = 32

    const val DESC_CONTEXT = "Landroid/content/Context;"
    const val DESC_STRING = "Ljava/lang/String;"
    const val DESC_OBJECT = "Ljava/lang/Object;"

    /** classes.dex / classes2.dex … 的入口名模式与排序。 */
    val DEX_ENTRY = Regex("^classes\\d*\\.dex$")

    fun dexOrder(name: String): Int =
        if (name == "classes.dex") {
            1
        } else {
            name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
        }

    val COLLECTION_TYPES: Set<String> =
        setOf(
            "Ljava/util/List;",
            "Ljava/util/Collection;",
            "Ljava/util/concurrent/CopyOnWriteArrayList;",
            "Ljava/util/ArrayList;",
        )

    /** 侧边栏 EntryBean Parcelable 字段的语义顺序（下标与 PARCEL_TYPES 一一对应）。 */
    val PARCEL_SEMANTICS: List<String> =
        listOf(
            "alias",
            "label",
            "iconRes",
            "lottieAsset",
            "lottieNight",
            "lottieScale",
            "type",
            "pkg",
            "activity",
            "recommendOrder",
            "category",
            "isZoomWindow",
            "isHidden",
            "mutiUserId",
            "isZoomCloneEnable",
            "intentString",
            "lastVisibleTimeMs",
        )

    /** EntryBean Parcelable 17 个字段的类型描述符，与 PARCEL_SEMANTICS 对齐。 */
    val PARCEL_TYPES: List<String> =
        listOf(
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "F",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "J",
            "I",
            "Z",
            "Z",
            "I",
            "Z",
            "Ljava/lang/String;",
            "J",
        )

    /**
     * ColorOS 15（侧边栏 15.5.7 实证）的 EntryBean Parcel 字段顺序。
     * ItemBean 多一个 mIconLink；EntryBean 用布尔 mIsCloned 代替 mutiUserId /
     * isZoomCloneEnable / lastVisibleTimeMs，并多出 mExtraData；mIsCloned 在
     * writeToParcel 里按两个位置各写一次。
     */
    val LEGACY_PARCEL_SEMANTICS: List<String> =
        listOf(
            "alias",
            "label",
            "iconRes",
            "iconLink",
            "lottieAsset",
            "lottieNight",
            "lottieScale",
            "type",
            "pkg",
            "activity",
            "isCloned",
            "recommendOrder",
            "category",
            "isZoomWindow",
            "isHidden",
            "isZoomCloneEnable",
            "extraData",
            "intentString",
        )

    /** ColorOS 15 EntryBean Parcelable 18 次读取的类型序列，与 LEGACY_PARCEL_SEMANTICS 对齐。 */
    val LEGACY_PARCEL_TYPES: List<String> =
        listOf(
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "F",
            "I",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
            "Z",
            "J",
            "I",
            "Z",
            "Z",
            "Z",
            "Ljava/lang/String;",
            "Ljava/lang/String;",
        )

    class ParcelSchema(val semantics: List<String>, val types: List<String>)

    /** 已知的 EntryBean writeToParcel 字段读取形态；按完整类型序列匹配，不依赖版本号。 */
    val PARCEL_SCHEMAS: List<ParcelSchema> =
        listOf(
            ParcelSchema(PARCEL_SEMANTICS, PARCEL_TYPES),
            ParcelSchema(LEGACY_PARCEL_SEMANTICS, LEGACY_PARCEL_TYPES),
        )

    fun parcelSchemaFor(types: List<String>): ParcelSchema? =
        PARCEL_SCHEMAS.firstOrNull { schema -> schema.types == types }

    /**
     * 每条 Dalvik 指令占用的 16-bit code unit 数（不包含内联的 switch / array payload）。
     * 共享只读表：调用方不得修改。
     */
    val INSN_WIDTH: IntArray =
        IntArray(256) { 1 }.also { width ->
            intArrayOf(
                0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f,
                0x20, 0x22, 0x23, 0x29, 0x2d, 0x2e, 0x2f, 0x30, 0x31,
            ).forEach { width[it] = 2 }
            for (op in 0x32..0x3d) width[op] = 2
            for (op in 0x44..0x6d) width[op] = 2
            for (op in 0xd0..0xe2) width[op] = 2
            for (op in 0x6e..0x72) width[op] = 3
            for (op in 0x74..0x78) width[op] = 3
            intArrayOf(0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c)
                .forEach { width[it] = 3 }
            width[0x18] = 5
            width[0xfa] = 4
            width[0xfb] = 4
            width[0xfc] = 3
            width[0xfd] = 3
            width[0xfe] = 2
            width[0xff] = 2
        }
}
