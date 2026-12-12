package dev.pawllpaper.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.*
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.storage.*
import dev.pawllpaper.feature.devices.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.json.JSONObject
import org.junit.*
import java.io.File
import java.util.UUID

class DevicesCrashRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun oldReceiptsDoNotRestoreRemovedTab() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val inbox = File(context.filesDir,"desktop-inbox").apply { mkdirs() }
        val ids = listOf(UUID.randomUUID().toString(),UUID.randomUUID().toString())
        val database = Room.inMemoryDatabaseBuilder(context,WallpaperDatabase::class.java).build()
        val root = File(context.cacheDir,"receipt-test-${System.nanoTime()}").apply { mkdirs() }
        val store = ViewModelStore()
        try {
            ids.forEachIndexed { index,id ->
                File(inbox,"$id.package").writeText("test fixture")
                File(inbox,"$id.json").writeText(JSONObject().put("title","Duplicate-name receipt ${index+1}").put("name","same.zip").put("bytes",12).put("sha256","").toString())
            }
            val model = ViewModelProvider(store,object: ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST") override fun <T: ViewModel> create(modelClass: Class<T>): T = DevicesViewModel(WallpaperRepository(context,database,root),context) as T
            })[DevicesViewModel::class.java]
            compose.setContent { PawllpaperTheme { DevicesScreen("No desktop connected",model,{}) } }
            compose.onNodeWithText("Received").assertDoesNotExist()
            compose.onNodeWithText("Connect").assertIsSelected()
            compose.onNodeWithText("Import").performClick().assertIsSelected()
            compose.onNodeWithText("Duplicate-name receipt 1").assertDoesNotExist()
            compose.onNodeWithText("Duplicate-name receipt 2").assertDoesNotExist()
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
            ids.forEach { id -> File(inbox,"$id.package").delete(); File(inbox,"$id.json").delete() }
            database.close(); root.deleteRecursively()
        }
    }
}
