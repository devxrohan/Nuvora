package com.devxrohan.nuvora

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

internal val LocalForYouStudioShelf = staticCompositionLocalOf<StudioShelf?> { null }

internal fun providerHomeRowKey(provider: ProviderRef, section: String?) =
    "cloud-row:${provider.key.length}:${provider.key}${section.orEmpty()}"

@Composable
internal fun ProviderHomeShelf(
    key: String, providers: List<ProviderRef>, catalog: ProviderCatalog, artwork: TmdbService,
    tmdbKey: String, open: (ProviderTitle) -> Unit,
) {
    val encoded = key.removePrefix("cloud-row:")
    val length = encoded.substringBefore(':').toIntOrNull() ?: return
    val providerAndSection = encoded.substringAfter(':')
    if (length !in 1..providerAndSection.length) return
    val provider = providers.firstOrNull { it.key == providerAndSection.take(length) } ?: return
    val section = providerAndSection.drop(length)
    var retry by remember(key) { mutableIntStateOf(0) }
    val result by produceState<Result<ProviderSection?>?>(null, provider, section, retry) {
        value = null
        value = try {
            val rows = catalog.home(provider)
            Result.success(if (section.isBlank()) rows.firstOrNull()
                else rows.firstOrNull { it.name == section || it.id == section })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    val row = result?.getOrNull()
    if (filterExplicitContentEnabled() && explicitCategory(row?.name)) return
    val visible = row?.titles.orEmpty().visibleCatalogTitles()
    if (row != null && visible.isEmpty() && filterExplicitContentEnabled()) return
    HomeCardRow(key, "cloud", "provider:${provider.key}") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${provider.name} / ${row?.name ?: section.ifBlank { appStringResource(R.string.ui_label_ae31ad5d6f76) }}", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            when {
                result == null -> CatalogShelfPlaceholder()
                result?.isFailure == true -> TextButton(onClick = { retry++ }, modifier = Modifier.padding(horizontal = 16.dp).tvFocusHighlight()) {
                    ActionLabel(appStringResource(R.string.setup_retry))
                }
                row == null -> Text(appTranslatedText("This row is currently empty."), Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> MediaHorizontalList(visible.distinctBy(ProviderTitle::key), ProviderTitle::key) { title ->
                    ProviderPoster(title, artwork, catalog, catalogCard = true, tmdbKey = tmdbKey) { open(title) }
                }
            }
        }
    }
}

private suspend fun <T> optionalResult(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
internal fun PersonalizedShelf(catalog: TmdbService, open: (TmdbTitle) -> Unit) {
    val shelf = LocalForYouStudioShelf.current?.takeIf { it.pinned } ?: return
    val picks = shelf.picks.visibleCatalogTitles()
    if (picks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(appTranslatedText("For You"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        MediaHorizontalList(picks, { it.title.key }) { pick ->
            PosterCard(pick.title, catalog, false, catalogCard = true) { open(pick.title) }
        }
    }
}

internal data class UpcomingEpisode(val title: TmdbTitle, val date: LocalDate, val season: Int, val episode: Int, val name: String)
