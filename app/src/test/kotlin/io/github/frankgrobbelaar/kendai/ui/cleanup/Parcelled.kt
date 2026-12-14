package io.github.frankgrobbelaar.kendai.ui.cleanup

import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle

/**
 * What [saved] holds, through a Parcel, as Android keeps it while kendai is closed: only what a
 * Bundle can keep.
 */
internal fun parcelled(saved: SavedStateHandle): SavedStateHandle {
    val bundle = Bundle()
    for (key in saved.keys()) {
        when (val value = saved.get<Any>(key)) {
            is String -> bundle.putString(key, value)
            is IntArray -> bundle.putIntArray(key, value)
            is Int -> bundle.putInt(key, value)
            else -> error("$key holds $value, which isn't kept")
        }
    }
    val parcel = Parcel.obtain()
    try {
        parcel.writeBundle(bundle)
        parcel.setDataPosition(0)
        val restored = checkNotNull(parcel.readBundle(SavedStateHandle::class.java.classLoader))
        return SavedStateHandle(
            saved.keys().associateWith { key ->
                when (saved.get<Any>(key)) {
                    is String -> restored.getString(key)
                    is IntArray -> restored.getIntArray(key)
                    else -> restored.getInt(key)
                }
            }
        )
    } finally {
        parcel.recycle()
    }
}
