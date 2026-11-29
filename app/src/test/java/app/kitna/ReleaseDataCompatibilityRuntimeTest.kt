package app.kitna

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.BookBackup
import app.kitna.data.LocalStore
import app.kitna.data.ReceiptStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/** Real Room files and JPEG bytes, without erasing or replacing another installation's test data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ReleaseDataCompatibilityRuntimeTest {
    private class IsolatedBookContext(base: Context, private val directory: File) : ContextWrapper(base) {
        private val prefix = "release-${directory.name}-${directory.parentFile!!.name}-"
        private fun folder(name: String) = File(directory, name).apply { check(isDirectory || mkdirs()) }
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = folder("files")
        override fun getCacheDir() = folder("cache")
        override fun getNoBackupFilesDir() = folder("no-backup")
        override fun getDatabasePath(name: String): File {
            // Room's framework helper may pass an absolute no-backup path back to Context.
            // Prefixing that path again creates an invalid nested Windows drive path.
            val requested = File(name)
            val target = if (requested.isAbsolute) requested else File(folder("databases"), name)
            check(target.canonicalPath.startsWith(directory.canonicalPath + File.separator)) { "Database escaped the isolated test installation: $target" }
            val parent = checkNotNull(target.parentFile)
            check(parent.isDirectory || parent.mkdirs()) { "Could not create test database directory: $parent" }
            return target
        }
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
    }
    private fun version(context: Context, number: Long) {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.setLongVersionCode(number)
        shadowOf(context.packageManager).installPackage(info)
    }
    private suspend fun receipt(context: Context, color: Int): ReceiptPhoto {
        val source = File(context.cacheDir, "receipt-${newId()}.png")
        val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return try { ReceiptStore(context).importPhoto(Uri.fromFile(source)) } finally { source.delete() }
    }

    @Test fun versionNineBookAndCompleteZipRetainBalancesPaymentPortionsDeletedHistoryAndReceiptBytes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        // Robolectric includes this test's full name in app.cacheDir (186+ characters on
        // Windows). Its nested DB path exceeds Windows MAX_PATH for legacy native SQLite.
        // A short host temp root still gives two isolated, real app/database directories.
        val root = Files.createTempDirectory("kitna-rel-").toFile()
        val sourceContext = IsolatedBookContext(app, File(root, "source"))
        val targetContext = IsolatedBookContext(app, File(root, "target"))
        val oldPhoto = receipt(sourceContext, Color.BLUE)
        val currentPhoto = receipt(sourceContext, Color.RED)
        val a = Group("a", "Trip", listOf("self", "alex"), kind = "Trip", simplifyDebts = false, budget = 100000)
        val b = Group("b", "Home", listOf("self", "alex"), kind = "Home", simplifyDebts = false)
        val direct = Group("d", "Alex", listOf("self", "alex"), kind = "Direct", simplifyDebts = false)
        var oldBook = Book(people = listOf(Person("self", "Maya"), Person("alex", "Alex", email = "alex@example.com", phone = "+919876543210")), groups = listOf(a, b, direct))
        val bill = Expense("bill-a", a.id, "Hotel", 50001, mapOf("alex" to 50001), mapOf("self" to 50001), category = "Travel", date = "2026-10-11", notes = "Original receipt stays in history", receipts = listOf(oldPhoto))
        oldBook = BookActions.saveExpense(oldBook, bill)
        oldBook = BookActions.saveExpense(oldBook, bill.copy(receipts = listOf(currentPhoto), notes = "Updated receipt"))
        oldBook = BookActions.saveExpense(oldBook, Expense("bill-b", b.id, "Rent", 30002, mapOf("alex" to 30002), mapOf("self" to 30002), date = "2026-10-12"))
        oldBook = BookActions.saveExpense(oldBook, Expense("direct", direct.id, "Dinner", 20003, mapOf("alex" to 20003), mapOf("self" to 20003), date = "2026-10-13"))
        oldBook = BookActions.saveComment(oldBook, Comment("comment", bill.id, "Keep this conversation", time = 100, authorId = "alex"))
        oldBook = BookActions.saveExpense(oldBook, Expense("deleted", b.id, "Cancelled shopping", 1000, mapOf("self" to 1000), mapOf("alex" to 1000), date = "2026-10-10"))
        oldBook = BookActions.deleteExpense(oldBook, "deleted")
        val plan = FriendSettlements.plan(oldBook, Settlement("11111111-1111-4111-8111-111111111111", "friend:alex", "self", "alex", 60001, method = "UPI", date = "2026-11-20", reference = "Actual payment"), "alex")
        val paidBook = FriendSettlements.save(oldBook, plan)
        assertEquals(2, plan.records.size)
        assertEquals(-40005L, Accounting.friendBalances(paidBook).getValue("alex"))
        val removedPortion = paidBook.settlements.first()
        val beforeUpgrade = BookActions.deleteSettlement(paidBook, removedPortion.id)
        val undo = DeletionUndo.captureSettlements(beforeUpgrade, listOf(removedPortion))
        val expectedBalances = Accounting.friendBalances(beforeUpgrade)
        val receiptBytes = BookBackup.referencedPhotos(beforeUpgrade).associate { it.id to ReceiptStore(sourceContext).fileFor(it).readBytes() }

        version(sourceContext, 9)
        val oldStore = LocalStore(sourceContext)
        try { oldStore.load(); oldStore.replace(beforeUpgrade) } finally { oldStore.close() }
        version(sourceContext, 10)
        val candidateStore = LocalStore(sourceContext)
        val zip = ByteArrayOutputStream()
        try {
            candidateStore.load()
            assertEquals(beforeUpgrade, candidateStore.book.value)
            assertEquals(expectedBalances, Accounting.friendBalances(candidateStore.book.value!!))
            val copy = File(sourceContext.noBackupFilesDir, "upgrade-backups/before-version-10.json")
            assertEquals(beforeUpgrade, candidateStore.json.decodeFromString<Book>(copy.readText()))
            candidateStore.update { DeletionUndo.settlements(it, undo) }
            assertEquals(paidBook.settlements.associateBy { it.id }, candidateStore.book.value!!.settlements.associateBy { it.id })
            assertEquals(-40005L, Accounting.friendBalances(candidateStore.book.value!!).getValue("alex"))
            BookBackup(sourceContext, candidateStore).exportZip(candidateStore.book.value!!, zip)
        } finally { candidateStore.close() }
        val expectedRestored = LocalStore(sourceContext).let { reopened -> try { reopened.load(); reopened.book.value!! } finally { reopened.close() } }
        assertTrue(expectedRestored.expenses.single { it.id == "deleted" }.deleted)
        assertTrue(expectedRestored.revisions.any { oldPhoto in it.expense.receipts })
        assertEquals(listOf(currentPhoto), expectedRestored.expenses.single { it.id == bill.id }.receipts)
        assertEquals("Keep this conversation", expectedRestored.comments.single().text)

        val entries = linkedSetOf<String>()
        ZipInputStream(ByteArrayInputStream(zip.toByteArray())).use { archive -> while (true) { val entry = archive.nextEntry ?: break; entries += entry.name } }
        assertEquals(setOf("book.json", "receipts/${oldPhoto.id}.jpg", "receipts/${currentPhoto.id}.jpg"), entries)
        val restoredStore = LocalStore(targetContext)
        try {
            restoredStore.load()
            BookBackup(targetContext, restoredStore).restoreZip(ByteArrayInputStream(zip.toByteArray()))
            assertEquals(SharedBooks.portable(expectedRestored), restoredStore.book.value)
            assertEquals(Accounting.friendBalances(expectedRestored), Accounting.friendBalances(restoredStore.book.value!!))
            receiptBytes.forEach { (id, bytes) ->
                val photo = BookBackup.referencedPhotos(restoredStore.book.value!!).single { it.id == id }
                ReceiptStore(targetContext).verify(photo)
                assertArrayEquals(bytes, ReceiptStore(targetContext).fileFor(photo).readBytes())
                assertArrayEquals(bytes, ReceiptStore(sourceContext).fileFor(photo).readBytes())
            }
            BookValidation.validate(restoredStore.book.value!!)
        } finally { restoredStore.close() }
    }
}
