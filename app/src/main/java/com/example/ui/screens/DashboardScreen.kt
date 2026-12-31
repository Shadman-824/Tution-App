package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.LocationHelper
import com.example.data.MatchStatus
import com.example.data.TuitionMatch
import com.example.data.TuitionSource
import com.example.data.TutorProfile
import com.example.data.UiState
import com.example.ui.components.StatTile
import com.example.ui.components.TuitionMatchCard
import com.example.ui.theme.AmberBright
import com.example.ui.theme.DeepTeal
import com.example.ui.theme.ScoreHigh

private enum class MatchFilter(val label: String) {
    ALL("All"),
    SUITABLE("Suitable"),
    SAVED("Saved"),
    CONTACTED("Contacted")
}

@Composable
fun DashboardScreen(
    profileState: UiState<TutorProfile?>,
    matchesState: UiState<List<TuitionMatch>>,
    sourcesState: UiState<List<TuitionSource>>,
    isAnalyzing: Boolean,
    onOpenQuickScan: () -> Unit,
    onOpenScreenshotScan: () -> Unit,
    onOpenTrainer: () -> Unit,
    onSelectMatch: (TuitionMatch) -> Unit,
    onToggleSave: (TuitionMatch) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedFilter by remember { mutableStateOf(MatchFilter.ALL) }

    val profile = (profileState as? UiState.Success)?.data
    val matches = (matchesState as? UiState.Success)?.data.orEmpty()
    val sources = (sourcesState as? UiState.Success)?.data.orEmpty()

    val suitableCount = remember(matches) { matches.count { it.suitable } }
    val activeSourcesCount = remember(sources) { sources.count { it.active } }
    val avgSalary = remember(matches) {
        val priced = matches.map { it.salaryAmount }.filter { it > 0L }
        if (priced.isEmpty()) 0L else priced.average().toLong()
    }

    val filteredMatches = remember(matches, selectedFilter) {
        when (selectedFilter) {
            MatchFilter.ALL -> matches.filter { it.statusEnum != MatchStatus.DISMISSED }
            MatchFilter.SUITABLE -> matches.filter { it.suitable && it.statusEnum != MatchStatus.DISMISSED }
            MatchFilter.SAVED -> matches.filter { it.statusEnum == MatchStatus.SAVED }
            MatchFilter.CONTACTED -> matches.filter { it.statusEnum == MatchStatus.CONTACTED }
        }
    }

    val heroPreview = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_hero_scout_1798622721554)
    } else null

    val emptyPreview = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_matches_1798622722197)
    } else null

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero Radar Summary Banner
            item(key = "hero_banner") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(DeepTeal)
                ) {
                    AsyncImage(
                        model = R.drawable.img_hero_scout_1798622721554,
                        contentDescription = "Tuition radar backdrop",
                        placeholder = heroPreview,
                        error = heroPreview,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(24.dp))
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xDD081D24),
                                        Color(0xB80E343D),
                                        Color(0xEB07181E)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Live Tuition Radar",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (profile?.hasHomeCoordinates == true) {
                                            Icons.Rounded.MyLocation
                                        } else {
                                            Icons.Rounded.LocationOn
                                        },
                                        contentDescription = null,
                                        tint = AmberBright,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = profile?.homeAddress?.takeIf { it.isNotBlank() }
                                            ?: "Tap Train AI to pin your home location",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFD6E6E8),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color(0x33FFFFFF),
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable(onClick = onOpenTrainer)
                                    .testTag("hero_train_ai_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = "Open AI Trainer",
                                        tint = AmberBright,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }

                        // Compact KPI Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StatTile(
                                label = "Suitable",
                                value = suitableCount.toString(),
                                accent = ScoreHigh,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                label = "Sources",
                                value = activeSourcesCount.toString(),
                                accent = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                label = "Avg Pay",
                                value = if (avgSalary > 0L) "${avgSalary / 1000}k" else "—",
                                accent = AmberBright,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Quick Action Bar
            item(key = "quick_actions") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenQuickScan,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("quick_scan_post_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DocumentScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan Post", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenScreenshotScan,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("quick_scan_image_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ImageSearch,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Screenshot", maxLines = 1)
                    }
                }
            }

            // Analyzing progress indicator
            item(key = "analyzing_banner") {
                AnimatedVisibility(visible = isAnalyzing) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "AI is extracting salary, contacts, location & match score…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            // Trained Criteria Preview Strip
            if (profile != null && profile.preferredSubjects.isNotEmpty()) {
                item(key = "trained_strip") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenTrainer)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = profile.trainingSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Filter Chips Row
            item(key = "filter_chips") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(MatchFilter.entries) { filter ->
                        val selected = filter == selectedFilter
                        FilterChip(
                            selected = selected,
                            onClick = { selectedFilter = filter },
                            label = {
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.testTag("filter_${filter.name.lowercase()}")
                        )
                    }
                }
            }

            // Content States
            when (matchesState) {
                is UiState.Loading -> {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
                is UiState.Error -> {
                    item(key = "error") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = matchesState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
                is UiState.Success -> {
                    if (filteredMatches.isEmpty()) {
                        item(key = "empty") {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    AsyncImage(
                                        model = R.drawable.img_empty_matches_1798622722197,
                                        contentDescription = "No matches yet illustration",
                                        placeholder = emptyPreview,
                                        error = emptyPreview,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth(0.75f)
                                            .aspectRatio(4f / 3f)
                                            .clip(RoundedCornerShape(16.dp))
                                    )
                                    Text(
                                        text = if (selectedFilter == MatchFilter.ALL) {
                                            "No tuition posts scanned yet"
                                        } else {
                                            "No ${selectedFilter.label.lowercase()} offers here"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Share or paste any post from your Facebook tuition groups or tuition apps. AI will extract salary, phone number, and Google Maps distance.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = onOpenQuickScan,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text("Analyze Your First Post")
                                    }
                                }
                            }
                        }
                    } else {
                        items(filteredMatches, key = { it.id }) { match ->
                            TuitionMatchCard(
                                match = match,
                                onClick = { onSelectMatch(match) },
                                onToggleSave = { onToggleSave(match) },
                                onCallFirst = { phone -> LocationHelper.dialPhone(context, phone) },
                                onOpenMap = {
                                    LocationHelper.openInGoogleMaps(
                                        context,
                                        match.locationText.ifBlank { match.title },
                                        match.jobLat,
                                        match.jobLng
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
