package org.odk.collect.android.adapters

import android.content.Context
import android.database.MatrixCursor
import android.provider.BaseColumns
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.odk.collect.android.R
import org.odk.collect.android.database.DatabaseObjectMapper
import org.odk.collect.android.database.instances.DatabaseInstanceColumns
import org.odk.collect.formstest.InstanceFixtures

@RunWith(AndroidJUnit4::class)
class InstanceListCursorAdapterTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setup() {
        context.setTheme(R.style.Theme_Collect)
    }

    // smap - HistoryActivity uses this adapter without setting a click listener
    @Test
    fun `clicking a row with no listener set does nothing`() {
        val adapter = createAdapter()

        val row = adapter.getView(0, null, FrameLayout(context))

        row.performClick()
    }

    @Test
    fun `clicking a row passes its position to the listener`() {
        val adapter = createAdapter()
        var clicked: Int? = null
        adapter.setOnItemClickListener { _, position -> clicked = position }

        val row = adapter.getView(0, null, FrameLayout(context))
        row.performClick()

        assertThat(clicked, equalTo(0))
    }

    private fun createAdapter(): InstanceListCursorAdapter {
        val values = DatabaseObjectMapper.getValuesFromInstance(InstanceFixtures.instance(), "")
        val columns = values.keySet().toList() + BaseColumns._ID
        val cursor = MatrixCursor(columns.toTypedArray())
        cursor.addRow(columns.map { if (it == BaseColumns._ID) 1L else values.get(it) })

        return InstanceListCursorAdapter(
            context,
            R.layout.form_chooser_list_item,
            cursor,
            arrayOf(DatabaseInstanceColumns.DISPLAY_NAME, DatabaseInstanceColumns.DELETED_DATE),
            intArrayOf(R.id.form_title, R.id.form_subtitle2),
            false
        )
    }
}
