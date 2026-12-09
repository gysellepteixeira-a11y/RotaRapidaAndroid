package com.gy.rotarapida

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class PickerFlowTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val device=UiDevice.getInstance(inst)
    private val pkg="com.gy.rotarapida.s24pairlab"
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup)
        (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun waitText(query:BySelector):UiObject2 =
        requireNotNull(device.wait(Until.findObject(query),12000)) {
            val visible=device.findObjects(By.text(Pattern.compile(".+"))).map { it.text }
            "Missing $query in ${device.currentPackageName}; visible=$visible"
        }
    private fun tapFiles() = waitText(By.res(pkg,"select_documents")).click()
    private fun createImage(name:String):android.net.Uri {
        val resolver=inst.targetContext.contentResolver
        val values=ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/PickerFlow")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val uri=requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
        val b=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
        requireNotNull(resolver.openOutputStream(uri)).use { b.compress(Bitmap.CompressFormat.JPEG,90,it) }
        b.recycle()
        values.clear(); values.put(MediaStore.Images.Media.IS_PENDING,0)
        resolver.update(uri,values,null,null)
        return uri
    }

    @Test fun openNativeGalleryCancelAndExplainEmptySelection() {
        ActivityScenario.launch(PairActivity::class.java).use { scenario ->
            val galleryButton=By.res(pkg,"select_gallery")
            val bounds=waitText(galleryButton).visibleBounds
            assertTrue(device.click(bounds.centerX(),bounds.centerY()))
            assertTrue(device.wait(Until.gone(galleryButton),10000))
            assertNotEquals(pkg,device.currentPackageName)
            device.pressBack()
            waitText(By.textContains("Seleção cancelada"))
            scenario.onActivity { a ->
                val items=views(a.window.decorView)
                items.filterIsInstance<Button>().single { it.text.startsWith("Medir") }.performClick()
                assertTrue(items.filterIsInstance<TextView>().any { it.text.startsWith("Nenhuma imagem selecionada") })
            }
        }
    }

    @Test fun unavailableGalleryShowsRecoveryAtSelectionControls() {
        ActivityScenario.launch(PairActivity::class.java).use {
            val monitor=object:android.app.Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                    throw android.content.ActivityNotFoundException("No picker in this test")
                }
            }
            inst.addMonitor(monitor)
            try {
                waitText(By.res(pkg,"select_gallery")).click()
                waitText(By.textContains("0 imagens selecionadas\nNão foi possível abrir Galeria"))
                assertTrue(waitText(By.res(pkg,"select_documents")).isEnabled)
            } finally { inst.removeMonitor(monitor) }
        }
    }

    @Test fun nativeDocumentsReturnsOneThenTwoImagesAndKeepsDraftOnCancel() {
        val first="lab-first-2438.jpg"
        val second="lab-second-2439.jpg"
        val uris=listOf(createImage(first),createImage(second))
        try {
            ActivityScenario.launch(PairActivity::class.java).use { scenario ->
                fun file(name:String)=waitText(By.text(Pattern.compile(Pattern.quote(name.substringBeforeLast('.'))+"(?:\\.jpg)?")))
                tapFiles()
                file(first).click()
                waitText(By.text("1 imagem selecionada"))
                scenario.onActivity { a ->
                    val items=views(a.window.decorView)
                    items.filterIsInstance<Button>().single { it.text.startsWith("Medir") }.performClick()
                    assertTrue(items.filterIsInstance<TextView>().any { it.text.contains("$first — falta o gabarito") })
                    items.filterIsInstance<EditText>().single { it.text.contains(first) }.setText("$first|-")
                }
                tapFiles()
                file(first).longClick()
                file(second).click()
                waitText(By.text(Pattern.compile("(?i)open|select|done"))).click()
                waitText(By.text("2 imagens selecionadas"))
                tapFiles()
                assertTrue(device.wait(Until.gone(By.res(pkg,"select_documents")),10000))
                device.pressBack()
                waitText(By.textContains("2 imagens selecionadas\nSeleção cancelada"))
                scenario.recreate()
                scenario.onActivity { a ->
                    val draft=views(a.window.decorView).filterIsInstance<EditText>().single { it.text.contains(first) }.text
                    assertTrue(draft.contains("$first|-"))
                    assertTrue(draft.contains("$second|?"))
                }
            }
        } finally {
            uris.forEach { inst.targetContext.contentResolver.delete(it,null,null) }
        }
    }
}
