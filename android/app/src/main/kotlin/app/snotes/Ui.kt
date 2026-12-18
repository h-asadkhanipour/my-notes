package app.snotes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Small helpers that build styled plain-Android views. No libraries. */
class Ui(private val context: Context, val p: Palette) {

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun tint(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    fun shape(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    fun ripple(view: View, radiusDp: Int) {
        view.isClickable = true
        view.isFocusable = true
        view.foreground = RippleDrawable(
            ColorStateList.valueOf(tint(p.text, 40)),
            null,
            shape(Color.WHITE, radiusDp),
        )
    }

    /** Layout parameters with margins in dp. Start and end follow the layout direction. */
    fun lp(
        width: Int = MATCH,
        height: Int = WRAP,
        start: Int = 0,
        top: Int = 0,
        end: Int = 0,
        bottom: Int = 0,
        weight: Float = 0f,
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(width, height, weight).apply {
        marginStart = dp(start)
        marginEnd = dp(end)
        topMargin = dp(top)
        bottomMargin = dp(bottom)
    }

    fun row(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun column(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    /**
     * userText = true for text the user typed (titles, categories, note bodies): the
     * direction follows the first strong character. userText = false for interface text:
     * the direction follows the app language.
     */
    fun label(
        value: String,
        size: Float = 15f,
        color: Int = p.text,
        bold: Boolean = false,
        userText: Boolean = false,
    ): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            // User text: the direction follows the first strong character of each paragraph.
            // Interface text: it follows the app language, so a Persian sentence that starts
            // with a Latin word or an emoji is still laid out right to left.
            textDirection = if (userText) View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_LOCALE
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        }

    fun field(
        initial: String,
        hintText: String,
        multiline: Boolean = false,
        password: Boolean = false,
        fill: Int = p.surface,
        ltr: Boolean = false,
        groupAmount: Boolean = false,
    ): EditText = EditText(context).apply {
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT
        }
        // Ask the keyboard not to learn from what is typed into a notes vault.
        imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        setText(if (groupAmount) groupAmountInput(initial) else initial)
        hint = hintText
        setTextColor(p.text)
        setHintTextColor(p.muted)
        textSize = 16f
        background = shape(fill, 12, p.outline)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        // ltr = true for passphrase, folder, device name and amount fields.
        textDirection = if (ltr) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        if (multiline) {
            minLines = 10
            gravity = Gravity.TOP or Gravity.START
        }
        if (groupAmount) watchGrouping(this)
    }

    /** Keeps an amount field grouped in threes while typing; the flag stops the watcher from calling itself. */
    private fun watchGrouping(e: EditText) {
        e.addTextChangedListener(object : TextWatcher {
            private var busy = false
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (busy || s == null) return
                val original = s.toString()
                val grouped = groupAmountInput(original)
                if (grouped == original) return
                val pos = groupedCursor(original, e.selectionStart, grouped)
                busy = true
                s.replace(0, s.length, grouped)
                busy = false
                e.setSelection(pos.coerceIn(0, e.text.length))
            }
        })
    }

    private fun buttonBase(
        value: String,
        fill: Int?,
        textColor: Int,
        stroke: Int?,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = value
        textSize = 16f
        setTextColor(textColor)
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(14), dp(20), dp(14))
        if (fill != null || stroke != null) {
            background = shape(fill ?: Color.TRANSPARENT, 14, stroke)
        }
        setOnClickListener { onClick() }
    }.also { ripple(it, 14) }

    fun primaryButton(value: String, onClick: () -> Unit): TextView =
        buttonBase(value, p.primary, p.onPrimary, null, onClick)

    fun outlineButton(value: String, onClick: () -> Unit): TextView =
        buttonBase(value, null, p.text, p.outline, onClick)

    fun dangerButton(value: String, onClick: () -> Unit): TextView =
        buttonBase(value, null, p.danger, tint(p.danger, 110), onClick)

    fun textButton(value: String, onClick: () -> Unit): TextView =
        buttonBase(value, null, p.primary, null, onClick)

    fun pill(value: String, filled: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 14f
            setTextColor(if (filled) p.onPrimary else p.text)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = if (filled) shape(p.primary, 20) else shape(p.surface, 20, p.outline)
            setOnClickListener { onClick() }
        }.also { ripple(it, 20) }

    fun chip(value: String, selected: Boolean, accent: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 14f
            setTextColor(if (selected) p.onPrimary else p.text)
            if (selected) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = shape(if (selected) accent else tint(accent, 46), 18)
            setOnClickListener { onClick() }
        }.also { ripple(it, 18) }

    fun badge(value: String, accent: Int, textColor: Int = p.text, userText: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = 12f
            setTextColor(textColor)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = shape(tint(accent, 52), 10)
            textDirection = if (userText) View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_LOCALE
        }

    fun card(): LinearLayout = column().apply {
        background = shape(p.surface, 16, p.outline)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    fun banner(message: String, danger: Boolean = false): LinearLayout = column().apply {
        background = shape(if (danger) tint(p.danger, 36) else p.warnBg, 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(label(message, 14f, if (danger) p.danger else p.warnText, userText = false))
    }

    fun emptyState(titleText: String, bodyText: String): LinearLayout = card().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(
            label(titleText, 18f, bold = true, userText = false).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            },
        )
        addView(
            label(bodyText, 14f, p.muted, userText = false).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            },
            lp(top = 6),
        )
    }

    fun fab(onClick: () -> Unit): TextView = TextView(context).apply {
        text = "+"
        textSize = 30f
        gravity = Gravity.CENTER
        setTextColor(p.onPrimary)
        background = GradientDrawable().apply {
            setShape(GradientDrawable.OVAL)
            setColor(p.primary)
        }
        elevation = dp(6).toFloat()
        contentDescription = context.getString(R.string.add_note)
        isClickable = true
        setOnClickListener { onClick() }
    }

}
