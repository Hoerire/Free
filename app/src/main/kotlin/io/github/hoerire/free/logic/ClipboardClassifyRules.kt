package io.github.hoerire.free.logic

/**
 * 剪贴板文本的分类编排：按固定顺序调用各类别规则，再去重并限制条数。
 *
 * 各类别的先后顺序即优先级：电话、坐标、链接、快递单号、地址；前面都没有结果时才轮到普通文字搜索，
 * 有可执行结果时不追加搜索，避免一次复制弹出过多建议气泡。存在 http(s) 链接时不再判断 app 深链。
 */
internal object ClipboardClassifyRules {
    /**
     * 文本里全部可执行条目，按优先级排序、去重并限制条数。
     *
     * 一张地点卡片会同时含地址、电话与分享链接，每一条各自成为一条建议气泡。
     */
    fun classifyAll(text: String?): List<ClipboardMatch> {
        val results = mutableListOf<ClipboardMatch>()
        if (text == null) return results
        val value = ClipboardTextRules.javaTrim(text)
        if (value.isEmpty() || value.length > 4096) return results
        val display = ClipboardTextRules.shorten(value, 140)

        // 分享卡片把链接与地址 / 电话混在一起：去掉 URL 后再扫描，
        // 链接旁边的条目才不会被漏掉。
        val plain = ClipboardLinkRules.stripUrls(value)
        var phone = ClipboardPhoneRules.phoneNumber(value)
        if (phone == null) phone = ClipboardPhoneRules.phoneInLines(plain)
        if (phone != null) results.add(ClipboardMatch(ClipboardKinds.PHONE, phone, display, null))

        val coords = ClipboardAddressRules.coordinates(plain)
        if (coords != null) {
            results.add(ClipboardMatch(ClipboardKinds.COORDINATES, coords, display, null))
        }

        // 一次复制的文本里可能有多条链接（聊天记录、收藏夹、分享合集）。
        // 每条链接各成一条建议，在气泡队列里并排存在；只取第一条时，
        // 复制三个链接只会出现一条「打开链接」。
        val urls = ClipboardLinkRules.allUrls(value)
        if (urls.isNotEmpty()) {
            // 闲鱼分享用的是 m.tb.cn 短链，与淘宝同域，只能靠分享文案里的闲鱼标记区分归属。
            val xianyuShare = ClipboardLinkApps.isXianyuShare(value)
            for (url in urls) {
                val shopping = ClipboardLinkApps.isShoppingUrl(url)
                val appPackage =
                    if (xianyuShare && ClipboardLinkApps.isTaobaoFamilyHost(url)) {
                        ClipboardLinkApps.IDLEFISH_PACKAGE
                    } else {
                        ClipboardLinkApps.appPackageForUrl(url)
                    }
                results.add(
                    ClipboardMatch(
                        if (shopping) ClipboardKinds.SHOPPING else ClipboardKinds.LINK,
                        url,
                        ClipboardLinkRules.linkDisplay(url),
                        appPackage,
                    ),
                )
            }
        } else {
            val deep = ClipboardLinkRules.deepLink(value)
            if (deep != null) {
                results.add(
                    ClipboardMatch(ClipboardKinds.APP_LINK, deep, display, ClipboardLinkApps.appPackageForScheme(deep)),
                )
            }
        }

        val express = ClipboardExpressRules.expressNumber(plain)
        if (express != null) results.add(ClipboardMatch(ClipboardKinds.EXPRESS, express, display, null))

        val addr = ClipboardAddressRules.address(plain)
        if (addr != null) results.add(ClipboardMatch(ClipboardKinds.ADDRESS, addr, display, null))

        // 普通文字（一个词或一小段话）没有电话 / 链接 / 地址 / 快递单号等可执行内容时，
        // 退化为「用浏览器搜索」；有可执行结果时不追加搜索，避免一次复制弹出过多建议气泡。
        if (results.isEmpty()) {
            val query = ClipboardSearchRules.searchQuery(value)
            if (query != null) {
                results.add(ClipboardMatch(ClipboardKinds.SEARCH, query, ClipboardTextRules.shorten(query, 140), null))
            }
        }

        // 只保留优先级最高的若干条，同一个值不重复出现。
        val unique = mutableListOf<ClipboardMatch>()
        for (candidate in results) {
            var duplicate = false
            for (kept in unique) {
                if (kept.value == candidate.value) {
                    duplicate = true
                    break
                }
            }
            if (!duplicate) unique.add(candidate)
            if (unique.size >= ClipboardKinds.MAX_RESULTS) break
        }
        return unique
    }
}
