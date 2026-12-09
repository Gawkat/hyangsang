package dev.kettu.hyangsang.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import dev.kettu.hyangsang.ui.utils.SearchTerms

/** A bare search field for a top bar, which brings its own buttons. Searching hides the keyboard. */
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val state = rememberTextFieldState(query)
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    // The query comes back one recomposition later, by when more may have been typed. A query
    // the field reported is only catching up, so the field is set only to one changed elsewhere
    val reported = remember { ArrayDeque<String>() }
    var lastText by remember { mutableStateOf(query) }
    // Follows the query when it changes elsewhere, such as by the clear button
    LaunchedEffect(query) {
        val caughtUp = reported.indexOf(query)
        if (caughtUp >= 0) {
            repeat(caughtUp + 1) { reported.removeFirst() }
        } else {
            reported.clear()
            lastText = query
            if (state.text.toString() != query) state.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect {
            if (it != lastText) {
                lastText = it
                reported.addLast(it)
                currentOnQueryChange(it)
            }
        }
    }
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { focusManager.clearFocus() },
        decorator = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                innerTextField()
            }
        },
        modifier = modifier
    )
}

/** [text] with the matches of [search] marked, or as it is without a search. */
@Composable
fun highlighted(text: String, search: SearchTerms?): AnnotatedString {
    if (search == null) return AnnotatedString(text)
    return search.highlight(
        text,
        SpanStyle(
            background = MaterialTheme.colorScheme.tertiaryContainer,
            color = MaterialTheme.colorScheme.onTertiaryContainer
        )
    )
}
