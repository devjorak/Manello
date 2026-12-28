package com.manello.piano

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.ref.WeakReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeavingTest {
    private fun visit(): WeakReference<AppModel> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = ViewModelStore()
        val model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppModel::class.java]
        model.onVisible()
        shadowOf(Looper.getMainLooper()).idle()
        model.onHidden()
        store.clear()
        shadowOf(Looper.getMainLooper()).idle()
        return WeakReference(model)
    }

    /** The piano sounds are large. If the app kept them each time it is left, it would run out of memory. */
    @Test fun `nothing of the app stays when it is left`() {
        val left = visit()
        for (i in 0 until 40) {
            if (left.get() == null) break
            System.gc()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(100)
        }
        assertNull(left.get())
    }
}
