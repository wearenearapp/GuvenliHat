package com.guvenlihat

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.TextView

/** Büyük tuşlu numara çevirme ekranı. Sistem "Ara/Çevir" istekleri de buraya gelir. */
class DialpadActivity : BaseActivity() {

    private lateinit var display: TextView
    private val number = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LockedGuard.unlocked(this)) {
            finish()
            return
        }
        val root = Ui.column(this, 16)
        root.setBackgroundColor(Ui.BG)

        intent?.data?.schemeSpecificPart?.let { pre ->
            number.append(pre.filter { it.isDigit() || it == '+' || it == '*' || it == '#' })
        }

        display = Ui.label(this, "", 38f, Ui.TEXT, bold = true)
        display.gravity = Gravity.CENTER
        display.minHeight = Ui.dp(this, 80)
        root.addView(display)

        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("*", "0", "#"))
        for (rowKeys in keys) {
            val row = Ui.row(this)
            // Tuş takımı sağdan sola dillerde de 1 2 3 dizilir
            row.layoutDirection = View.LAYOUT_DIRECTION_LTR
            for (k in rowKeys) {
                row.addView(Ui.weighted(Ui.button(this, k, Ui.KEY, 34f) {
                    if (number.length < 20) number.append(k)
                    refresh()
                }))
            }
            root.addView(row)
        }

        val bottom = Ui.row(this)
        bottom.addView(Ui.weighted(Ui.compact(Ui.button(this, tr("⌫ Sil"), Ui.GRAY, 24f) {
            if (number.isNotEmpty()) number.deleteCharAt(number.length - 1)
            refresh()
        }, 24f)))
        bottom.addView(Ui.weighted(Ui.button(this, tr("📞 Ara"), Ui.GREEN, 28f) {
            CallFlow.start(this, number.toString())
        }, weight = 2f))
        root.addView(bottom)

        root.addView(Ui.button(this, tr("Geri"), Ui.GRAY, 20f) { finish() })

        val sc = Ui.scroll(this, root)
        setContentView(sc)
        Ui.edgeToEdge(this, sc)
        refresh()
    }

    private fun refresh() {
        display.text = if (number.isEmpty()) tr("Numara Girin") else number.toString()
        display.textDirection = if (number.isEmpty()) View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_LTR
        display.setTextColor(if (number.isEmpty()) Ui.GRAY else Ui.TEXT)
    }
}
