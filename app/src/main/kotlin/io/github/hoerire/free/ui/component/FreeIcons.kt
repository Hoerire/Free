package io.github.hoerire.free.ui.component

/**
 * 自研图标集。
 *
 * 统一按 24x24 网格、2 单位圆头线条绘制；不引入任何图标库。
 * 同一个概念在语义相近时复用同一组线条（例如各种滑动方向），保证观感一致。
 */
internal object FreeIcons {
    val Home = FreeIconSpec {
        path(listOf(4f to 11f, 12f to 4f, 20f to 11f))
        path(listOf(6.5f to 9.5f, 6.5f to 19f, 17.5f to 19f, 17.5f to 9.5f))
    }

    val ArrowBack = FreeIconSpec {
        line(19f, 12f, 5f, 12f)
        path(listOf(11f to 6f, 5f to 12f, 11f to 18f))
    }

    val ChevronRight = FreeIconSpec {
        path(listOf(10f to 6f, 16f to 12f, 10f to 18f))
    }

    val Add = FreeIconSpec {
        line(12f, 5f, 12f, 19f)
        line(5f, 12f, 19f, 12f)
    }

    val Remove = FreeIconSpec { line(6f, 12f, 18f, 12f) }

    val Check = FreeIconSpec {
        path(listOf(5.5f to 12.5f, 10f to 17f, 18.5f to 6.5f))
    }

    val Search = FreeIconSpec {
        circle(10.5f, 10.5f, 6f)
        line(15f, 15f, 20f, 20f)
    }

    val Notifications = FreeIconSpec {
        path(listOf(6.5f to 16f, 6.5f to 11f, 8f to 7f, 12f to 5.5f, 16f to 7f, 17.5f to 11f, 17.5f to 16f))
        line(5f, 16f, 19f, 16f)
        line(10f, 19f, 14f, 19f)
    }

    val Block = FreeIconSpec {
        circle(12f, 12f, 9f)
        line(5.6f, 18.4f, 18.4f, 5.6f)
    }

    val DoNotDisturbOn = FreeIconSpec {
        circle(12f, 12f, 9f)
        line(8f, 8f, 16f, 16f)
        line(16f, 8f, 8f, 16f)
    }

    val Info = FreeIconSpec {
        circle(12f, 12f, 9f)
        circle(12f, 8f, 0.9f, filled = true)
        line(12f, 11f, 12f, 16.5f)
    }

    val PowerSettingsNew = FreeIconSpec {
        arc(12f, 12f, 8f, 120f, 300f)
        line(12f, 4f, 12f, 11.5f)
    }

    val Extension = FreeIconSpec {
        roundRect(5f, 10f, 19f, 19f, 2f)
        roundRect(9f, 5f, 15f, 10f, 2f)
    }

    val AccountTree = FreeIconSpec {
        line(6f, 5f, 6f, 19f)
        line(6f, 9f, 17f, 9f)
        line(17f, 9f, 17f, 15f)
        circle(6f, 19f, 1.6f)
        circle(17f, 15f, 1.6f)
    }

    val Tune = FreeIconSpec {
        line(4f, 8f, 20f, 8f)
        line(4f, 16f, 20f, 16f)
        circle(9f, 8f, 2.4f)
        circle(15f, 16f, 2.4f)
    }

    val Timer = FreeIconSpec {
        circle(12f, 13f, 8f)
        line(12f, 13f, 12f, 9f)
        line(12f, 13f, 15f, 15f)
        line(9f, 3f, 15f, 3f)
    }

    val Speed = FreeIconSpec {
        arc(12f, 14f, 8f, 180f, 180f)
        line(12f, 14f, 16.5f, 8.5f)
        circle(12f, 14f, 1.2f, filled = true)
    }

    val Widgets = FreeIconSpec {
        roundRect(4f, 4f, 11f, 11f, 2f)
        roundRect(13f, 4f, 20f, 11f, 2f)
        roundRect(4f, 13f, 11f, 20f, 2f)
        roundRect(13f, 13f, 20f, 20f, 2f)
    }

    val Apps = FreeIconSpec {
        for (x in listOf(6f, 12f, 18f)) {
            for (y in listOf(6f, 12f, 18f)) circle(x, y, 1.6f, filled = true)
        }
    }

    val Layers = FreeIconSpec {
        path(listOf(4f to 9f, 12f to 5f, 20f to 9f, 12f to 13f), closed = true)
        path(listOf(4f to 13f, 12f to 17f, 20f to 13f))
    }

    val ContentCopy = FreeIconSpec {
        roundRect(8f, 8f, 20f, 20f, 2.5f)
        path(listOf(16f to 4f, 4f to 4f, 4f to 16f))
    }

    val ContentPaste = FreeIconSpec {
        roundRect(5f, 5f, 19f, 21f, 2f)
        roundRect(9f, 2.5f, 15f, 7f, 1.5f)
    }

    val Description = FreeIconSpec {
        roundRect(5f, 3f, 19f, 21f, 2f)
        line(8f, 9f, 16f, 9f)
        line(8f, 13f, 16f, 13f)
        line(8f, 17f, 13f, 17f)
    }

    val Lock = FreeIconSpec {
        roundRect(5.5f, 10f, 18.5f, 20f, 2.5f)
        arc(12f, 10f, 4.5f, 180f, 180f)
    }

    val LockOpen = FreeIconSpec {
        roundRect(5.5f, 10f, 18.5f, 20f, 2.5f)
        arc(17f, 10f, 4.5f, 180f, 180f)
    }

    val VisibilityOff = FreeIconSpec {
        path(listOf(3f to 12f, 7f to 7.5f, 12f to 6f, 17f to 7.5f, 21f to 12f), closed = false)
        path(listOf(3f to 12f, 7f to 16.5f, 12f to 18f, 17f to 16.5f, 21f to 12f))
        circle(12f, 12f, 3.2f)
        line(4.5f, 19.5f, 19.5f, 4.5f)
    }

    val Lightbulb = FreeIconSpec {
        circle(12f, 10f, 5f)
        line(10f, 16f, 14f, 16f)
        line(10.5f, 19f, 13.5f, 19f)
    }

    val LightMode = FreeIconSpec {
        circle(12f, 12f, 4.2f)
        line(12f, 2.5f, 12f, 5f)
        line(12f, 19f, 12f, 21.5f)
        line(2.5f, 12f, 5f, 12f)
        line(19f, 12f, 21.5f, 12f)
        line(5.5f, 5.5f, 7.2f, 7.2f)
        line(16.8f, 16.8f, 18.5f, 18.5f)
        line(5.5f, 18.5f, 7.2f, 16.8f)
        line(16.8f, 7.2f, 18.5f, 5.5f)
    }

    val AutoAwesome = FreeIconSpec {
        path(listOf(12f to 3f, 14f to 10f, 21f to 12f, 14f to 14f, 12f to 21f, 10f to 14f, 3f to 12f, 10f to 10f), closed = true)
    }

    val Flare = FreeIconSpec {
        circle(12f, 12f, 3.5f)
        line(12f, 2.5f, 12f, 6f)
        line(12f, 18f, 12f, 21.5f)
        line(2.5f, 12f, 6f, 12f)
        line(18f, 12f, 21.5f, 12f)
    }

    val BlurCircular = FreeIconSpec {
        circle(12f, 12f, 3f, filled = true)
        circle(12f, 5f, 1.6f, filled = true)
        circle(12f, 19f, 1.6f, filled = true)
        circle(5f, 12f, 1.6f, filled = true)
        circle(19f, 12f, 1.6f, filled = true)
    }

    val Contrast = FreeIconSpec {
        circle(12f, 12f, 9f)
        path(listOf(12f to 3f, 12f to 21f, 19.4f to 16.4f, 19.4f to 7.6f), closed = true, filled = true)
    }

    val Opacity = FreeIconSpec {
        path(listOf(12f to 3f, 6f to 11f, 6f to 15f, 9f to 19f, 12f to 20f, 15f to 19f, 18f to 15f, 18f to 11f), closed = true)
    }

    val Straighten = FreeIconSpec {
        roundRect(3f, 8f, 21f, 16f, 1.5f)
        line(7f, 8f, 7f, 11f)
        line(11f, 8f, 11f, 11f)
        line(15f, 8f, 15f, 11f)
        line(19f, 8f, 19f, 11f)
    }

    val CropPortrait = FreeIconSpec {
        roundRect(7f, 3f, 17f, 21f, 2f)
    }

    val ScreenRotation = FreeIconSpec {
        roundRect(7f, 5f, 17f, 19f, 2f)
        arc(12f, 12f, 10f, 200f, 120f)
    }

    val PictureInPicture = FreeIconSpec {
        roundRect(3f, 5f, 21f, 19f, 2f)
        roundRect(12.5f, 11.5f, 19f, 17f, 1f)
    }

    val OpenInFull = FreeIconSpec {
        line(9f, 15f, 4f, 20f)
        line(4f, 20f, 4f, 15f)
        line(4f, 20f, 9f, 20f)
        line(15f, 9f, 20f, 4f)
        line(20f, 4f, 15f, 4f)
        line(20f, 4f, 20f, 9f)
    }

    val ZoomOutMap = FreeIconSpec {
        path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
        path(listOf(15f to 4f, 20f to 4f, 20f to 9f))
        path(listOf(4f to 15f, 4f to 20f, 9f to 20f))
        path(listOf(20f to 15f, 20f to 20f, 15f to 20f))
    }

    val ZoomIn = FreeIconSpec {
        circle(10.5f, 10.5f, 6f)
        line(15f, 15f, 20f, 20f)
        line(8f, 10.5f, 13f, 10.5f)
        line(10.5f, 8f, 10.5f, 13f)
    }

    val OpenInNew = FreeIconSpec {
        roundRect(4f, 8f, 16f, 20f, 2f)
        path(listOf(13f to 4f, 20f to 4f, 20f to 11f))
        line(20f, 4f, 11f, 13f)
    }

    val UnfoldMore = FreeIconSpec {
        path(listOf(8f to 10f, 12f to 6f, 16f to 10f))
        path(listOf(8f to 14f, 12f to 18f, 16f to 14f))
    }

    val UnfoldLess = FreeIconSpec {
        path(listOf(8f to 6f, 12f to 10f, 16f to 6f))
        path(listOf(8f to 18f, 12f to 14f, 16f to 18f))
    }

    val SwapVert = FreeIconSpec {
        line(8f, 4f, 8f, 20f)
        path(listOf(4.5f to 7.5f, 8f to 4f, 11.5f to 7.5f))
        line(16f, 20f, 16f, 4f)
        path(listOf(12.5f to 16.5f, 16f to 20f, 19.5f to 16.5f))
    }

    val SwipeUp = FreeIconSpec {
        line(12f, 20f, 12f, 5f)
        path(listOf(7f to 10f, 12f to 5f, 17f to 10f))
    }

    val SwipeDown = FreeIconSpec {
        line(12f, 4f, 12f, 19f)
        path(listOf(7f to 14f, 12f to 19f, 17f to 14f))
    }

    val SwipeRight = FreeIconSpec {
        line(4f, 12f, 19f, 12f)
        path(listOf(14f to 7f, 19f to 12f, 14f to 17f))
    }

    val Gesture = FreeIconSpec {
        path(listOf(5f to 18f, 8f to 9f, 11f to 14f, 14f to 7f, 19f to 12f))
    }

    val TouchApp = FreeIconSpec {
        circle(12f, 7f, 2.4f)
        line(12f, 9.5f, 12f, 14f)
        line(12f, 14f, 8f, 18f)
        line(12f, 14f, 16f, 18f)
    }

    val Waves = FreeIconSpec {
        path(listOf(3f to 9f, 7f to 6.5f, 12f to 9f, 17f to 6.5f, 21f to 9f))
        path(listOf(3f to 14f, 7f to 11.5f, 12f to 14f, 17f to 11.5f, 21f to 14f))
        path(listOf(3f to 19f, 7f to 16.5f, 12f to 19f, 17f to 16.5f, 21f to 19f))
    }

    val ElectricalServices = FreeIconSpec {
        path(listOf(13f to 3f, 6f to 13f, 12f to 13f, 11f to 21f, 18f to 11f, 12f to 11f), closed = true)
    }

    val SignalCellularAlt = FreeIconSpec {
        roundRect(4f, 14f, 7f, 20f, 1f, filled = true)
        roundRect(10.5f, 9f, 13.5f, 20f, 1f, filled = true)
        roundRect(17f, 4f, 20f, 20f, 1f, filled = true)
    }

    val Refresh = FreeIconSpec {
        arc(12f, 12f, 8f, 30f, 300f)
        path(listOf(18f to 3.5f, 20.5f to 9f, 15f to 9.5f), closed = true, filled = true)
    }

    val SystemUpdate = FreeIconSpec {
        roundRect(6f, 3f, 18f, 21f, 2f)
        line(12f, 8f, 12f, 15f)
        path(listOf(9f to 11.5f, 12f to 15.5f, 15f to 11.5f))
    }

    val SpaceBar = FreeIconSpec {
        roundRect(4f, 9f, 20f, 16f, 3f)
        line(8f, 12.5f, 16f, 12.5f)
    }

    val Keyboard = FreeIconSpec {
        roundRect(3f, 7f, 21f, 17f, 2f)
        for (x in listOf(7f, 11f, 15f, 19f)) line(x, 10.5f, x, 10.5f)
        line(8f, 14f, 16f, 14f)
    }

    val PushPin = FreeIconSpec {
        circle(12f, 9f, 5f)
        line(12f, 14f, 12f, 21f)
    }

    val Adjust = FreeIconSpec {
        circle(12f, 12f, 8.5f)
        circle(12f, 12f, 3f, filled = true)
    }

    val CenterFocusStrong = FreeIconSpec {
        path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
        path(listOf(15f to 4f, 20f to 4f, 20f to 9f))
        path(listOf(4f to 15f, 4f to 20f, 9f to 20f))
        path(listOf(20f to 15f, 20f to 20f, 15f to 20f))
        circle(12f, 12f, 3f, filled = true)
    }

    val Image = FreeIconSpec {
        roundRect(3f, 5f, 21f, 19f, 2f)
        circle(8.5f, 10f, 1.8f, filled = true)
        path(listOf(4f to 17f, 9f to 12f, 13f to 16f, 16f to 13f, 20f to 17f))
    }

    val SportsEsports = FreeIconSpec {
        roundRect(2.5f, 8f, 21.5f, 17f, 4f)
        line(7f, 12.5f, 7f, 15.5f)
        line(5.5f, 14f, 8.5f, 14f)
        circle(17f, 12f, 1.2f, filled = true)
        circle(19.5f, 14.5f, 1.2f, filled = true)
    }

    val DeleteSweep = FreeIconSpec {
        roundRect(7f, 8f, 17f, 21f, 2f)
        line(4f, 8f, 20f, 8f)
        line(9.5f, 4.5f, 14.5f, 4.5f)
        line(10f, 12f, 10f, 17f)
        line(14f, 12f, 14f, 17f)
    }

    val Forum = FreeIconSpec {
        roundRect(3f, 4f, 15f, 13f, 2.5f)
        path(listOf(6f to 13f, 6f to 17f, 10f to 14f))
        roundRect(10f, 11f, 21f, 19f, 2.5f)
    }

    val Inventory2 = FreeIconSpec {
        path(listOf(4f to 8f, 20f to 8f, 20f to 20f, 4f to 20f), closed = true)
        path(listOf(4f to 8f, 12f to 4f, 20f to 8f))
        line(9.5f, 12f, 14.5f, 12f)
    }

    val PhoneAndroid = FreeIconSpec {
        roundRect(6.5f, 3f, 17.5f, 21f, 2.5f)
        line(10.5f, 18f, 13.5f, 18f)
    }

    val Memory = FreeIconSpec {
        roundRect(6.5f, 6.5f, 17.5f, 17.5f, 2f)
        line(9f, 3f, 9f, 6.5f)
        line(15f, 3f, 15f, 6.5f)
        line(9f, 17.5f, 9f, 21f)
        line(15f, 17.5f, 15f, 21f)
        line(3f, 9f, 6.5f, 9f)
        line(3f, 15f, 6.5f, 15f)
        line(17.5f, 9f, 21f, 9f)
        line(17.5f, 15f, 21f, 15f)
    }
}
