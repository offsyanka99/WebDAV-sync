package org.vovchenko.webdavsync.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import org.vovchenko.webdavsync.R
import org.vovchenko.webdavsync.ui.components.AppScaffold

/** Third-party libraries and their licenses, generated at build time by AboutLibraries. */
@Composable
fun LicensesScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val libraries by produceLibraries(R.raw.aboutlibraries)

    AppScaffold(
        title = "Open-source licenses",
        onBack = onBack,
        modifier = modifier,
    ) { innerPadding ->
        LibrariesContainer(
            libraries,
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding,
        )
    }
}
