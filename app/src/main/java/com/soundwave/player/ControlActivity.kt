package com.soundwave.player

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class ControlActivity : Activity() {

    private class AppItem(val label: String, val pkg: String, val icon: Drawable)

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var firstBuild = true
    private var cardIndex = 0

    private val shListener: () -> Unit = { runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sfx.init(this)
        ShizukuBridge.init(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        scroll = ScrollView(this)
        scroll.background = Ui.rect(this, Ui.BG, 0f)
        scroll.isFillViewport = true
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this, 18)
        body.setPadding(p, Ui.dp(this, 22), p, Ui.dp(this, 28))
        scroll.addView(body)
        setContentView(scroll)
        buildBody()
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridge.addListener(shListener)
        ShizukuBridge.tryBind()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        ShizukuBridge.removeListener(shListener)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun refresh() {
        if (!::body.isInitialized) return
        val sy = scroll.scrollY
        body.removeAllViews()
        buildBody()
        scroll.post { scroll.scrollTo(0, sy) }
    }

    private fun lp(topDp: Int = 12): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(MATCH, WRAP)
        p.topMargin = Ui.dp(this, topDp)
        return p
    }

    private fun addCard(v: View, topDp: Int = 12) {
        body.addView(v, lp(topDp))
        if (firstBuild) {
            v.alpha = 0f
            v.translationY = Ui.dp(this, 24).toFloat()
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(cardIndex * 70L).setDuration(380)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        cardIndex++
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    private fun buildBody() {
        cardIndex = 0

        val head = LinearLayout(this)
        head.orientation = LinearLayout.VERTICAL
        head.addView(Ui.text(this, "Панель управления", 26f, Ui.TEXT, true))
        head.addView(Ui.text(this, "Триггер-зона и макрос", 14f, Ui.MUTED), lp(2))
        addCard(head, 0)

        // --- Shizuku ---
        val st = ShizukuBridge.state()
        val shCard = when (st) {
            ShizukuBridge.State.NOT_INSTALLED -> statusCard(
                "Shizuku", Ui.BAD, "не установлен",
                "Нужен для быстрых тапов. Установи Shizuku и запусти его.", "Скачать Shizuku"
            ) { openUrl("https://shizuku.rikka.app/download/") }

            ShizukuBridge.State.NOT_RUNNING -> statusCard(
                "Shizuku", Ui.BAD, "не запущен",
                "Открой Shizuku и запусти через «Беспроводную отладку». После перезагрузки телефона запускать заново.",
                "Открыть Shizuku"
            ) {
                if (!ShizukuBridge.openShizukuApp(this)) toast("Не удалось открыть Shizuku")
            }

            ShizukuBridge.State.NEED_PERMISSION -> statusCard(
                "Shizuku", Ui.BAD, "нет доступа", "Выдай приложению доступ к Shizuku.", "Дать доступ"
            ) { ShizukuBridge.requestPermission() }

            ShizukuBridge.State.CONNECTING -> statusCard(
                "Shizuku", Ui.ACCENT2, "подключение…", null, null, null
            )

            ShizukuBridge.State.READY -> statusCard(
                "Shizuku", Ui.OK, "готов", null, null, null
            )
        }
        addCard(shCard)

        // --- Поверх других окон ---
        val canDraw = Settings.canDrawOverlays(this)
        addCard(
            statusCard(
                "Поверх других окон", if (canDraw) Ui.OK else Ui.BAD,
                if (canDraw) "разрешено" else "нужно разрешение",
                if (canDraw) null else "Без этого не появится панель и кнопки.",
                if (canDraw) null else "Разрешить"
            ) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        )

        // --- Уведомления (Android 13+) ---
        if (Build.VERSION.SDK_INT >= 33) {
            val ok = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            addCard(
                statusCard(
                    "Уведомления", if (ok) Ui.OK else Ui.BAD,
                    if (ok) "разрешены" else "нужно разрешение",
                    if (ok) null else "Нужны, чтобы панель жила в фоне.",
                    if (ok) null else "Разрешить"
                ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11) }
            )
        }

        addCard(targetCard())
        addCard(startCard(), 16)

        val hint = Ui.text(this, "После запуска появится кнопка ♪. Нажми её, чтобы открыть или закрыть панель.", 12f, Ui.MUTED)
        hint.gravity = Gravity.CENTER
        addCard(hint, 8)

        addCard(settingsCard(), 16)
        firstBuild = false
    }

    private fun statusCard(
        title: String,
        color: Int,
        status: String,
        hint: String?,
        actionLabel: String?,
        action: (() -> Unit)? = null
    ): View {
        val card = Ui.card(this)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(Ui.text(this, title, 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(Ui.text(this, "● $status", 13f, color, true))
        card.addView(row)
        if (hint != null) card.addView(Ui.text(this, hint, 13f, Ui.MUTED), lp(8))
        if (actionLabel != null && action != null) card.addView(Ui.button(this, actionLabel, true, action), lp(12))
        return card
    }

    private fun targetCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Приложение для триггер-зоны", 16f, Ui.TEXT, true))

        val pkg = Prefs.targetPkg(this)
        var label = "не выбрано"
        var icon: Drawable? = null
        if (pkg != null) {
            try {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                label = packageManager.getApplicationLabel(ai).toString()
                icon = packageManager.getApplicationIcon(ai)
            } catch (_: Exception) {
            }
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        if (icon != null) {
            val img = ImageView(this)
            img.setImageDrawable(icon)
            val s = Ui.dp(this, 44)
            val ip = LinearLayout.LayoutParams(s, s)
            ip.rightMargin = Ui.dp(this, 12)
            row.addView(img, ip)
        }
        row.addView(Ui.text(this, label, 15f, if (pkg == null) Ui.MUTED else Ui.TEXT, true))
        card.addView(row, lp(12))
        card.addView(Ui.button(this, "Выбрать приложение", false) { pickApp() }, lp(12))
        return card
    }

    private fun startCard(): View {
        val running = OverlayService.running
        val b = Ui.text(this, if (running) "ОСТАНОВИТЬ ПАНЕЛЬ" else "ЗАПУСТИТЬ", 18f, Color.WHITE, true)
        b.gravity = Gravity.CENTER
        val p = Ui.dp(this, 18)
        b.setPadding(p, p, p, p)
        b.background = if (running) Ui.grad(this, Ui.BAD, 0xFFF97316.toInt(), 18f)
        else Ui.grad(this, Ui.ACCENT, Ui.ACCENT2, 18f)
        Ui.pressFx(b)
        b.setOnClickListener { onStartStop() }
        return b
    }

    private fun onStartStop() {
        if (OverlayService.running) {
            OverlayService.stop(this)
            Sfx.play(Sfx.S.OFF)
            Ui.buzz(this, 20)
            refresh()
            return
        }
        if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
            Sfx.play(Sfx.S.ERROR)
            Ui.buzz(this, 50)
            toast("Сначала подключи Shizuku")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Sfx.play(Sfx.S.ERROR)
            Ui.buzz(this, 50)
            toast("Нужно разрешение «Поверх других окон»")
            return
        }
        OverlayService.start(this)
        Sfx.play(Sfx.S.SUCCESS)
        Ui.buzz(this, 30)
        val pkg = Prefs.targetPkg(this)
        if (pkg != null) {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            }
        }
        refresh()
    }

    private fun settingsCard(): View {
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Настройки", 16f, Ui.TEXT, true))
        card.addView(switchRow("Звуки интерфейса", Prefs.sound(this)) {
            Prefs.setSound(this, it)
            Sfx.enabled = it
        }, lp(12))
        card.addView(switchRow("Вибрация", Prefs.vibro(this)) { Prefs.setVibro(this, it) }, lp(12))
        card.addView(Ui.button(this, "Сменить код-ключ", false) { showCodeDialog() }, lp(14))
        return card
    }

    private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(Ui.text(this, label, 15f), LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = PillSwitch(this)
        sw.setState(checked, false)
        sw.onChange = onChange
        row.addView(sw)
        return row
    }

    private fun styledEdit(hintText: String): EditText {
        val et = EditText(this)
        et.hint = hintText
        et.setHintTextColor(Ui.MUTED)
        et.setTextColor(Ui.TEXT)
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        et.isSingleLine = true
        et.background = Ui.rect(this, Ui.CARD2, 12f, Ui.STROKE, 1f)
        val p = Ui.dp(this, 12)
        et.setPadding(p, p, p, p)
        return et
    }

    private fun makeDialog(content: View, widthDp: Int): Dialog {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setContentView(content)
        val w = dlg.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(Ui.dp(this, widthDp), WRAP)
            w.setDimAmount(0.7f)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        return dlg
    }

    // ---------- смена кода ----------

    private fun showCodeDialog() {
        val card = Ui.card(this)
        card.background = Ui.rect(this, Ui.CARD, 24f, Ui.STROKE, 1f)
        card.addView(Ui.text(this, "Новый код-ключ", 18f, Ui.TEXT, true))
        card.addView(Ui.text(this, "От 4 до 8 цифр", 13f, Ui.MUTED), lp(4))
        val et = styledEdit("Код")
        et.inputType = InputType.TYPE_CLASS_NUMBER
        et.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(8))
        card.addView(et, lp(12))
        val err = Ui.text(this, "", 13f, Ui.BAD)
        card.addView(err, lp(6))

        val dlg = makeDialog(card, 320)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val gap = Ui.dp(this, 10)
        row.addView(Ui.button(this, "Отмена", false) {
            Sfx.play(Sfx.S.CLOSE)
            dlg.dismiss()
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        val saveLp = LinearLayout.LayoutParams(0, WRAP, 1f)
        saveLp.leftMargin = gap
        row.addView(Ui.button(this, "Сохранить", true) {
            val v = et.text.toString()
            if (v.length in 4..8) {
                Prefs.setSecretCode(this, v)
                Sfx.play(Sfx.S.SUCCESS)
                toast("Код сохранён")
                dlg.dismiss()
            } else {
                Sfx.play(Sfx.S.ERROR)
                err.text = "Нужно от 4 до 8 цифр"
            }
        }, saveLp)
        card.addView(row, lp(8))
        dlg.show()
    }

    // ---------- выбор приложения ----------

    private fun pickApp() {
        toast("Загружаю список…")
        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(intent, 0)
                .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
                .filter { it.pkg != packageName }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
            runOnUiThread { showPicker(apps) }
        }.start()
    }

    private inner class AppAdapter(var data: List<AppItem>) : BaseAdapter() {
        override fun getCount(): Int = data.size
        override fun getItem(position: Int): Any = data[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = data[position]
            val ctx = this@ControlActivity
            val row = LinearLayout(ctx)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val p = Ui.dp(ctx, 10)
            row.setPadding(p, p, p, p)
            val img = ImageView(ctx)
            img.setImageDrawable(item.icon)
            val s = Ui.dp(ctx, 40)
            val ip = LinearLayout.LayoutParams(s, s)
            ip.rightMargin = Ui.dp(ctx, 12)
            row.addView(img, ip)
            row.addView(Ui.text(ctx, item.label, 15f, Ui.TEXT))
            return row
        }
    }

    private fun showPicker(all: List<AppItem>) {
        val card = Ui.card(this)
        card.background = Ui.rect(this, Ui.CARD, 24f, Ui.STROKE, 1f)
        card.addView(Ui.text(this, "Выбери приложение", 18f, Ui.TEXT, true))
        val search = styledEdit("Поиск")
        card.addView(search, lp(12))

        val adapter = AppAdapter(all)
        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.adapter = adapter
        card.addView(list, LinearLayout.LayoutParams(MATCH, Ui.dp(this, 380)).also { it.topMargin = Ui.dp(this, 10) })

        val dlg = makeDialog(card, 340)
        list.setOnItemClickListener { _, _, position, _ ->
            val item = adapter.data[position]
            Prefs.setTargetPkg(this, item.pkg)
            Sfx.play(Sfx.S.SUCCESS)
            Ui.buzz(this, 15)
            dlg.dismiss()
            refresh()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                adapter.data = if (q.isEmpty()) all else all.filter { it.label.lowercase().contains(q) }
                adapter.notifyDataSetChanged()
            }
        })
        Sfx.play(Sfx.S.OPEN)
        dlg.show()
    }
}
