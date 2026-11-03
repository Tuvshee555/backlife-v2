package com.backlife.feed.ui

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import com.backlife.feed.R
import com.backlife.feed.prefs.Prefs

/** Small helpers for passcode prompts. */
object PinDialog {

    private fun input(ctx: Context): Pair<FrameLayout, EditText> {
        val et = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = "••••"
            textAlignment = EditText.TEXT_ALIGNMENT_CENTER
            textSize = 24f
        }
        val pad = (20 * ctx.resources.displayMetrics.density).toInt()
        val wrap = FrameLayout(ctx).apply { setPadding(pad, pad / 2, pad, 0); addView(et) }
        return wrap to et
    }

    /** Ask for the existing passcode. [onResult] gets true when correct; cancel gives false. */
    fun verify(ctx: Context, onResult: (Boolean) -> Unit) {
        if (!Prefs.hasPin()) { onResult(true); return }
        val (wrap, et) = input(ctx)
        val dlg = AlertDialog.Builder(ctx)
            .setTitle(R.string.pin_enter)
            .setView(wrap)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel) { _, _ -> onResult(false) }
            .setOnCancelListener { onResult(false) }
            .create()
        dlg.setOnShowListener {
            et.requestFocus()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (Prefs.checkPin(et.text.toString())) { dlg.dismiss(); onResult(true) } else et.error = ctx.getString(R.string.pin_wrong)
            }
            et.setOnEditorActionListener { _, _, _ -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true }
        }
        dlg.show()
    }

    /** Choose a new passcode (entered twice). */
    fun create(ctx: Context, onDone: (String?) -> Unit) {
        val (wrap, et) = input(ctx)
        val dlg = AlertDialog.Builder(ctx)
            .setTitle(R.string.pin_set)
            .setView(wrap)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel) { _, _ -> onDone(null) }
            .setOnCancelListener { onDone(null) }
            .create()
        dlg.setOnShowListener {
            et.requestFocus()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = et.text.toString()
                if (pin.length !in 4..8) { et.error = ctx.getString(R.string.pin_set); return@setOnClickListener }
                dlg.dismiss()
                confirm(ctx, pin, onDone)
            }
        }
        dlg.show()
    }

    private fun confirm(ctx: Context, pin: String, onDone: (String?) -> Unit) {
        val (wrap, et) = input(ctx)
        val dlg = AlertDialog.Builder(ctx)
            .setTitle(R.string.pin_confirm)
            .setView(wrap)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel) { _, _ -> onDone(null) }
            .setOnCancelListener { onDone(null) }
            .create()
        dlg.setOnShowListener {
            et.requestFocus()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (et.text.toString() == pin) { dlg.dismiss(); onDone(pin) } else et.error = ctx.getString(R.string.pin_mismatch)
            }
        }
        dlg.show()
    }
}
