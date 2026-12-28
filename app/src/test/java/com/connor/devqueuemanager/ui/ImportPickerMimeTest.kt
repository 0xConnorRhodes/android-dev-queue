package com.connor.devqueuemanager.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** The settings import picker must accept every file type ("star slash
 *  star") so EMUI cannot hide .json files behind a MIME filter: its
 *  documents provider reports no MIME type for .json files. The parse
 *  step still validates whatever is picked (SettingsImportTest). */
class ImportPickerMimeTest {
    @Test
    fun pickerAcceptsAllFileTypes() {
        assertArrayEquals(arrayOf("*/*"), IMPORT_MIME_TYPES)
    }
}
