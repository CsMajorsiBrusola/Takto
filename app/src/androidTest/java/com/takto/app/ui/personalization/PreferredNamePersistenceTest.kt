package com.takto.app.ui.personalization

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferredNamePersistenceTest {
    @Test fun savesEditsAndRemovesPreferredNameLocally() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = PreferredName(context)
        val previous = preferences.value.orEmpty()
        try {
            preferences.save("   李 明   ")
            assertEquals("李 明", PreferredName(context).displayName)
            preferences.save("Jorge")
            assertEquals("Jorge", PreferredName(context).displayName)
            preferences.save("\u2003")
            assertEquals("Stranger", PreferredName(context).displayName)
        } finally {
            preferences.save(previous)
        }
    }
}
