package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.annotation.StringRes
import io.github.frankgrobbelaar.kendai.R

/** What a PDF's password is asked for, saying so and naming the button that tries it. */
internal enum class PasswordFor(@StringRes val ask: Int, @StringRes val action: Int) {
    /** To open it in the reader. */
    Reading(R.string.reader_password_ask, R.string.reader_password_open),

    /** To convert it, from the library. */
    Converting(R.string.convert_password_ask, R.string.convert_password_action),
}
