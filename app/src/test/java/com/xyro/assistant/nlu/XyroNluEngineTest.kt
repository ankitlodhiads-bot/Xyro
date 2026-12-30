package com.xyro.assistant.nlu

import com.xyro.assistant.model.AdjustAction
import com.xyro.assistant.model.LanguageMode
import com.xyro.assistant.model.ResearchSource
import com.xyro.assistant.model.ScrollDirection
import com.xyro.assistant.model.SettingTarget
import com.xyro.assistant.model.ToggleState
import com.xyro.assistant.model.XyroIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XyroNluEngineTest {

    @Test
    fun `hinglish light chalu kar do turns torch ON`() {
        val parsed = XyroNluEngine.parse("light chalu kar do")
        assertEquals(LanguageMode.HINGLISH, parsed.detectedLanguage)
        assertEquals(XyroIntent.Torch(ToggleState.ON), parsed.intent)
    }

    @Test
    fun `devanagari hindi torch on and off`() {
        val on = XyroNluEngine.parse("लाइट चालू कर दो")
        assertEquals(LanguageMode.HINDI, on.detectedLanguage)
        assertEquals(XyroIntent.Torch(ToggleState.ON), on.intent)

        val off = XyroNluEngine.parse("टॉर्च बंद करो")
        assertEquals(LanguageMode.HINDI, off.detectedLanguage)
        assertEquals(XyroIntent.Torch(ToggleState.OFF), off.intent)
    }

    @Test
    fun `english flashlight off`() {
        val parsed = XyroNluEngine.parse("turn off flashlight")
        assertEquals(LanguageMode.ENGLISH, parsed.detectedLanguage)
        assertEquals(XyroIntent.Torch(ToggleState.OFF), parsed.intent)
    }

    @Test
    fun `volume and brightness controls`() {
        val volUp = XyroNluEngine.parse("awaaz badhao")
        assertEquals(XyroIntent.Volume(AdjustAction.UP, null), volUp.intent)

        val volPct = XyroNluEngine.parse("set volume to 65%")
        assertEquals(XyroIntent.Volume(AdjustAction.SET_PERCENT, 65), volPct.intent)

        val bright = XyroNluEngine.parse("brightness 40%")
        assertEquals(XyroIntent.Brightness(AdjustAction.SET_PERCENT, 40), bright.intent)

        val mute = XyroNluEngine.parse("phone mute karo")
        assertEquals(XyroIntent.Volume(AdjustAction.MUTE, null), mute.intent)
    }

    @Test
    fun `settings intents`() {
        val wifi = XyroNluEngine.parse("wifi kholo")
        assertEquals(XyroIntent.OpenSetting(SettingTarget.WIFI, ToggleState.ON), wifi.intent)

        val bt = XyroNluEngine.parse("open bluetooth settings")
        assertEquals(XyroIntent.OpenSetting(SettingTarget.BLUETOOTH, null), bt.intent)

        val dnd = XyroNluEngine.parse("dnd chalu karo")
        assertEquals(XyroIntent.SetDnd(ToggleState.ON), dnd.intent)
    }

    @Test
    fun `app automation open close scroll tap back home`() {
        assertEquals(XyroIntent.OpenApp("whatsapp"), XyroNluEngine.parse("whatsapp kholo").intent)
        assertEquals(XyroIntent.OpenApp("instagram"), XyroNluEngine.parse("open instagram").intent)
        assertEquals(XyroIntent.Scroll(ScrollDirection.DOWN), XyroNluEngine.parse("niche scroll karo").intent)
        assertEquals(XyroIntent.Scroll(ScrollDirection.UP), XyroNluEngine.parse("ऊपर स्क्रॉल करो").intent)
        assertEquals(XyroIntent.GoHome, XyroNluEngine.parse("home screen pe jao").intent)
        assertEquals(XyroIntent.GoBack, XyroNluEngine.parse("peeche jao").intent)
        assertEquals(XyroIntent.CloseApp, XyroNluEngine.parse("close app").intent)
        assertEquals(XyroIntent.TapText("send"), XyroNluEngine.parse("tap send").intent)
    }

    @Test
    fun `voice calls in hinglish hindi and english`() {
        assertEquals(XyroIntent.CallContact("mummy"), XyroNluEngine.parse("Mummy ko call karo").intent)
        assertEquals(XyroIntent.CallContact("mummy"), XyroNluEngine.parse("मम्मी को कॉल करो").intent)
        assertEquals(XyroIntent.CallContact("rahul"), XyroNluEngine.parse("call Rahul").intent)
        assertEquals(XyroIntent.CallContact("9876543210"), XyroNluEngine.parse("dial 9876543210").intent)
    }

    @Test
    fun `habits tasks and calendar intents`() {
        val habit = XyroNluEngine.parse("add habit drink water")
        assertTrue(habit.intent is XyroIntent.HabitAdd)

        val task = XyroNluEngine.parse("add task buy groceries tomorrow")
        assertTrue(task.intent is XyroIntent.TaskAdd)
        assertEquals("Tomorrow", (task.intent as XyroIntent.TaskAdd).dueLabel)

        val cal = XyroNluEngine.parse("kal subah 9 baje meeting calendar me jodo")
        assertTrue(cal.intent is XyroIntent.CalendarAdd)
    }

    @Test
    fun `maps browse research and alarms`() {
        val map = XyroNluEngine.parse("Taj Mahal ka rasta dikhao")
        assertTrue(map.intent is XyroIntent.MapAction)
        assertTrue((map.intent as XyroIntent.MapAction).navigate)

        val yt = XyroNluEngine.parse("YouTube pe lofi music chalao")
        assertTrue(yt.intent is XyroIntent.WebResearch)
        assertEquals(ResearchSource.YOUTUBE, (yt.intent as XyroIntent.WebResearch).source)

        val alarm = XyroNluEngine.parse("subah 7 baje gym alarm lagao")
        assertEquals(XyroIntent.SetAlarm(7, 0, "Gym"), alarm.intent)

        val timer = XyroNluEngine.parse("5 minute ka timer lagao")
        assertEquals(XyroIntent.SetTimer(300, "Xyro Timer"), timer.intent)
    }

    @Test
    fun `compound open and search strips open and and accurately`() {
        val g1 = XyroNluEngine.parse("open google and search python")
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), g1.intent)

        val g2 = XyroNluEngine.parse("google kholo aur python search karo")
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), g2.intent)

        val g3 = XyroNluEngine.parse("open chrome and search weather today")
        assertEquals(XyroIntent.WebResearch("weather today", ResearchSource.GOOGLE), g3.intent)

        val yt2 = XyroNluEngine.parse("open youtube and play lofi beats")
        assertEquals(XyroIntent.WebResearch("lofi beats", ResearchSource.YOUTUBE), yt2.intent)

        val wk = XyroNluEngine.parse("open wikipedia and search einstein")
        assertEquals(XyroIntent.WebResearch("einstein", ResearchSource.WIKIPEDIA), wk.intent)

        val justGoogle = XyroNluEngine.parse("open google")
        assertEquals(XyroIntent.WebBrowse("https://www.google.com"), justGoogle.intent)

        // Real-world ASR variants that previously leaked "and" / "end" / "और" into the Google query
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google end search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google & search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google. and search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google.com and search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google and please search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("google open and search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google and python search").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("google par and python search").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google और search python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("ओपन गूगल और सर्च python").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("गूगल खोलो और python सर्च करो").intent)
        assertEquals(XyroIntent.WebResearch("python", ResearchSource.GOOGLE), XyroNluEngine.parse("open google एंड search python").intent)
    }

    @Test
    fun `reels shorts comments share and auto skip ads intents`() {
        assertEquals(XyroIntent.ReelNext, XyroNluEngine.parse("next").intent)
        assertEquals(XyroIntent.ReelNext, XyroNluEngine.parse("up").intent)
        assertEquals(XyroIntent.ReelNext, XyroNluEngine.parse("agla reel").intent)
        assertEquals(XyroIntent.ReelNext, XyroNluEngine.parse("अगला रील").intent)

        assertEquals(XyroIntent.ReelPrevious, XyroNluEngine.parse("previous").intent)
        assertEquals(XyroIntent.ReelPrevious, XyroNluEngine.parse("pichla reel").intent)

        assertEquals(XyroIntent.ReelComment(open = true), XyroNluEngine.parse("open comment").intent)
        assertEquals(XyroIntent.ReelComment(open = true), XyroNluEngine.parse("comment dikhao").intent)
        assertEquals(XyroIntent.ReelComment(open = false), XyroNluEngine.parse("close comment").intent)
        assertEquals(XyroIntent.ReelComment(open = false), XyroNluEngine.parse("comment band karo").intent)

        assertEquals(XyroIntent.ReelLike, XyroNluEngine.parse("like karo").intent)
        assertEquals(XyroIntent.ReelLike, XyroNluEngine.parse("like").intent)

        assertEquals(XyroIntent.ReelShare("whatsapp"), XyroNluEngine.parse("share to whatsapp").intent)
        assertEquals(XyroIntent.ReelShare("whatsapp"), XyroNluEngine.parse("whatsapp pe share karo").intent)
        assertEquals(XyroIntent.ReelShare(null), XyroNluEngine.parse("share karo").intent)

        assertEquals(XyroIntent.ReelSave, XyroNluEngine.parse("save reel").intent)
        assertEquals(XyroIntent.ReelFollow, XyroNluEngine.parse("follow karo").intent)
        assertEquals(XyroIntent.ReelFollow, XyroNluEngine.parse("subscribe").intent)
        assertEquals(XyroIntent.MediaPlayPause, XyroNluEngine.parse("pause").intent)
        assertEquals(XyroIntent.MediaPlayPause, XyroNluEngine.parse("play video").intent)

        assertEquals(XyroIntent.SkipAdNow, XyroNluEngine.parse("skip ad").intent)
        assertEquals(XyroIntent.SkipAdNow, XyroNluEngine.parse("skip the ad").intent)
        assertEquals(XyroIntent.SkipAdNow, XyroNluEngine.parse("ad skip karo").intent)
        assertEquals(XyroIntent.SkipAdNow, XyroNluEngine.parse("ad ko skip karo").intent)
        assertEquals(XyroIntent.SkipAdNow, XyroNluEngine.parse("विज्ञापन छोड़ें").intent)
        assertEquals(XyroIntent.SetAutoSkipAds(true), XyroNluEngine.parse("auto skip on").intent)
        assertEquals(XyroIntent.SetAutoSkipAds(false), XyroNluEngine.parse("auto skip off").intent)
        assertEquals(XyroIntent.SetAutoSkipAds(false), XyroNluEngine.parse("ad skip band karo").intent)

        // Multi-word phrasing regressions caught in audit
        assertEquals(XyroIntent.ReelShare("whatsapp"), XyroNluEngine.parse("share this reel to whatsapp").intent)
        assertEquals(XyroIntent.ReelComment(open = true), XyroNluEngine.parse("comment khol do").intent)
        assertEquals(XyroIntent.ReelNext, XyroNluEngine.parse("agla wala").intent)
        assertEquals(XyroIntent.ReelPrevious, XyroNluEngine.parse("pichla wala").intent)
        assertEquals(XyroIntent.MediaPlayPause, XyroNluEngine.parse("video roko").intent)
        assertEquals(XyroIntent.MediaPlayPause, XyroNluEngine.parse("video pause karo").intent)

        // Ensure compound YouTube query is not hijacked by bare "chalao"
        val yt = XyroNluEngine.parse("YouTube pe lofi chalao")
        assertTrue(yt.intent is XyroIntent.WebResearch)
        assertEquals(ResearchSource.YOUTUBE, (yt.intent as XyroIntent.WebResearch).source)
    }

    @Test
    fun `jarvis screen read whatsapp reminders tomorrow alarm and no google hijack`() {
        // Screen reader
        assertEquals(XyroIntent.ReadScreen, XyroNluEngine.parse("screen par kya dikh raha hai").intent)
        assertEquals(XyroIntent.ReadScreen, XyroNluEngine.parse("स्क्रीन पर क्या है").intent)
        assertEquals(XyroIntent.ReadScreen, XyroNluEngine.parse("read my screen").intent)
        assertEquals(XyroIntent.ReadScreen, XyroNluEngine.parse("ye padho").intent)

        // Google-suite apps open the app instead of searching Google
        assertEquals(XyroIntent.OpenApp("google chrome"), XyroNluEngine.parse("google chrome kholo").intent)
        assertEquals(XyroIntent.OpenApp("google photos"), XyroNluEngine.parse("open google photos").intent)
        assertEquals(XyroIntent.OpenApp("google drive"), XyroNluEngine.parse("google drive kholo").intent)

        // Local phone questions must NOT fall through to Google search
        assertTrue(XyroNluEngine.parse("notification kya hai").intent !is XyroIntent.WebResearch)
        assertTrue(XyroNluEngine.parse("mera message kya hai").intent !is XyroIntent.WebResearch)

        // Tomorrow & spoken Hindi alarms
        assertEquals(XyroIntent.SetAlarm(7, 0, "Xyro Alarm", 1), XyroNluEngine.parse("kal subah 7 baje ka alarm lagao").intent)
        assertEquals(XyroIntent.SetAlarm(6, 30, "Xyro Alarm", 1), XyroNluEngine.parse("kal sadhe 6 baje jaga dena").intent)
        assertEquals(XyroIntent.SetAlarm(7, 15, "Gym", 0), XyroNluEngine.parse("sawa 7 baje gym alarm lagao").intent)

        // WhatsApp & SMS messaging
        assertEquals(XyroIntent.SendMessage("rahul", "hello", viaWhatsApp = true), XyroNluEngine.parse("whatsapp par rahul ko message bhejo hello").intent)
        assertEquals(XyroIntent.SendMessage("rahul", "hello", viaWhatsApp = true), XyroNluEngine.parse("rahul ko hello whatsapp pe bhejo").intent)
        assertEquals(XyroIntent.SendMessage("rahul", "", viaWhatsApp = false), XyroNluEngine.parse("ye message rahul ko send kar do").intent)
        assertEquals(XyroIntent.SendMessage("rahul", "i reached", viaWhatsApp = true), XyroNluEngine.parse("send i reached to rahul on whatsapp").intent)

        // Real reminders (absolute tomorrow & relative minutes)
        val calTomorrow = XyroNluEngine.parse("kal subah 9 baje meeting yaad dila dena").intent as XyroIntent.CalendarAdd
        assertTrue(calTomorrow.timeLabel.startsWith("Tomorrow 09:00"))
        assertTrue((calTomorrow.triggerAtMillis ?: 0L) > System.currentTimeMillis())

        val calRel = XyroNluEngine.parse("10 minute baad paani peena yaad dila dena").intent as XyroIntent.CalendarAdd
        assertEquals("In 10m", calRel.timeLabel)
        assertTrue((calRel.triggerAtMillis ?: 0L) > System.currentTimeMillis())
    }
}
