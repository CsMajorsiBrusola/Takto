package com.takto.app.library

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

internal class FlowLibraryViewRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val preferences = context.getSharedPreferences("library_view", Context.MODE_PRIVATE)
            val previous = preferences.getString("mode", null)
            check(preferences.edit().putString("mode", LibraryViewMode.FLOW.name).commit())
            try {
                base.evaluate()
            } finally {
                val editor = preferences.edit()
                if (previous == null) editor.remove("mode") else editor.putString("mode", previous)
                check(editor.commit())
            }
        }
    }
}
