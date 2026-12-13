package dev.kettu.hyangsang.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.kettu.hyangsang.appContainer
import dev.kettu.hyangsang.data.local.entity.Book
import dev.kettu.hyangsang.data.local.entity.BookChapter
import dev.kettu.hyangsang.data.local.entity.ChapterInfo
import dev.kettu.hyangsang.data.repository.BookRepository
import dev.kettu.hyangsang.data.repository.charCount
import dev.kettu.hyangsang.parser.epub.EpubParser
import dev.kettu.hyangsang.playback.SpeechItem
import dev.kettu.hyangsang.playback.SpeechSource
import dev.kettu.hyangsang.ui.library.isFinished
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** A chapter open in the reader, and the block to show first. */
data class OpenChapter(val chapter: BookChapter, val startBlock: Int)

class BookReaderViewModel(
    private val bookId: Long,
    // A chapter to open at its start, as from the contents in the Library, instead of the position
    private val startChapter: Int?,
    private val bookRepository: BookRepository
) : ViewModel() {
    val book: StateFlow<Book?> = bookRepository.getBook(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val chapters: StateFlow<List<ChapterInfo>> = bookRepository.getChapterInfos(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _openChapter = MutableStateFlow<OpenChapter?>(null)
    val openChapter: StateFlow<OpenChapter?> = _openChapter.asStateFlow()

    // While a book from an older parser is parsed again, before it opens
    private val _updating = MutableStateFlow(false)
    val updating: StateFlow<Boolean> = _updating.asStateFlow()

    // Once the end of the book shows, it counts as read, wherever the list rests after that
    private var reachedEnd = false

    // Saves wait for the ones before them, so a quick scroll can't store an older position last
    private val saveMutex = Mutex()

    init {
        viewModelScope.launch {
            var current = bookRepository.getBook(bookId).first() ?: return@launch
            if (current.parserVersion < EpubParser.VERSION) {
                _updating.value = true
                try {
                    bookRepository.reparse(current)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The book opens as it was, and is tried again the next time
                    e.printStackTrace()
                } finally {
                    _updating.value = false
                }
                current = bookRepository.getBook(bookId).first() ?: return@launch
            }
            if (startChapter != null) {
                open(startChapter, 0)
            } else {
                // A finished book opens at its end without losing its place as read
                open(current.chapterIndex, current.blockIndex, atEnd = current.isFinished)
            }
        }
    }

    fun imageDir(book: Book): File = bookRepository.imageDir(book.folder)

    /** Opens a chapter at its start, from the contents or the end of another chapter. */
    fun openChapter(index: Int) {
        viewModelScope.launch { open(index, 0) }
    }

    private suspend fun open(index: Int, block: Int, atEnd: Boolean = false) {
        val chapter = bookRepository.getChapter(bookId, index)
            ?: bookRepository.getChapter(bookId, 0)
            ?: return
        val startBlock = if (chapter.chapterIndex == index) block.coerceIn(0, maxOf(0, chapter.content.lastIndex)) else 0
        reachedEnd = atEnd && chapter.chapterIndex == index
        _openChapter.value = OpenChapter(chapter, startBlock)
        savePosition(chapter, startBlock)
    }

    /** Stores [blockIndex] of the open chapter as the reading position. */
    fun onBlockVisible(blockIndex: Int) {
        val chapter = _openChapter.value?.chapter ?: return
        viewModelScope.launch { savePosition(chapter, blockIndex) }
    }

    /** Marks the book as read to the end, once the end of its last chapter shows. */
    fun onEndOfBook() {
        val chapter = _openChapter.value?.chapter ?: return
        reachedEnd = true
        viewModelScope.launch { savePosition(chapter, chapter.content.size) }
    }

    /**
     * [chapter] to read aloud, going on to the chapters after it. Each chapter reading goes on to
     * is stored as the reading position, since the reader may not be showing to store it.
     * [chapterName] names a chapter for the media controls, from its index and title.
     */
    fun speechItem(book: Book, chapter: BookChapter, chapterName: (Int, String?) -> String): SpeechItem =
        chapterSpeech(bookRepository, book, chapter, chapterName)

    private suspend fun savePosition(chapter: BookChapter, blockIndex: Int) = saveMutex.withLock {
        val totalChars = book.value?.totalChars ?: bookRepository.getBook(bookId).first()?.totalChars ?: 0
        val progress = if (reachedEnd) {
            totalChars
        } else {
            chapter.charsBefore + chapter.content.take(blockIndex).sumOf { it.charCount() }
        }
        bookRepository.savePosition(bookId, chapter.chapterIndex, blockIndex, progress)
    }

    companion object {
        fun factory(bookId: Long, startChapter: Int?): ViewModelProvider.Factory = viewModelFactory {
            initializer { BookReaderViewModel(bookId, startChapter, appContainer.bookRepository) }
        }
    }
}

// Doesn't hold on to the view model, since reading aloud can go on after the reader closes
private fun chapterSpeech(
    repository: BookRepository,
    book: Book,
    chapter: BookChapter,
    chapterName: (Int, String?) -> String
): SpeechItem = SpeechItem(
    source = SpeechSource.BookChapter(book.id, chapter.chapterIndex),
    title = book.title,
    subtitle = chapterName(chapter.chapterIndex, chapter.title),
    blocks = chapter.content,
    // Only a title the book gives, since a made-up one would be in the app's language
    heading = chapter.title?.takeIf { it.isNotBlank() },
    next = {
        repository.getChapter(book.id, chapter.chapterIndex + 1)?.let { next ->
            repository.savePosition(book.id, next.chapterIndex, 0, next.charsBefore)
            chapterSpeech(repository, book, next, chapterName)
        }
    }
)
