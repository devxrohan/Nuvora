package com.devxrohan.nuvora


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun rememberEpisodeOrder(): Pair<Boolean, () -> Unit> {
    val repository = LocalDetailSettings.current ?: return true to {}
    val settings by repository.settings.collectAsState()
    val oldestFirst = settings.episodesOldestFirst
    return oldestFirst to { repository.setEpisodesOldestFirst(!oldestFirst) }
}

@Composable
internal fun ProviderEpisodeFilters(
    seasonName: String,
    seasons: List<Pair<Int, String>>,
    selectedSeason: Int,
    chooseSeason: (Int) -> Unit,
    dub: DubStatus?,
    changeDub: (DubStatus) -> Unit,
    currentRange: String?,
    chooseRange: () -> Unit,
    ascending: Boolean,
    reverse: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var seasonMenu by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { seasonMenu = true }, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
            Text(seasonName)
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_action_chevron), null)
        }
        if (seasonMenu) ChoiceDialog(appStringResource(R.string.ui_season), seasons.map { it.first.toString() to it.second },
            selectedSeason.toString(), close = { seasonMenu = false }) { choice -> choice.toIntOrNull()?.let(chooseSeason) }
        currentRange?.let { label ->
            OutlinedButton(onClick = chooseRange, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) { Text(label) }
        }
        OutlinedButton(onClick = reverse, modifier = Modifier.tvFocusHighlight(verticalInset = 4.dp)) {
            Text(appStringResource(if (ascending) R.string.ui_oldest_first else R.string.ui_newest_first))
        }
        if (dub != null) {
            listOf(DubStatus.none to "All", DubStatus.subbed to "Subbed", DubStatus.dubbed to "Dubbed").forEach { (value, label) ->
                CatalogChoiceChip(dub == value, { changeDub(value) }, label = { Text(label) })
            }
        }
    }
}
