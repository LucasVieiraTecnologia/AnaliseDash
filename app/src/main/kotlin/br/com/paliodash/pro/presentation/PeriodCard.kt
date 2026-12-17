package br.com.paliodash.pro.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.paliodash.pro.domain.*
import br.com.paliodash.pro.service.TripMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import java.util.Locale

@Composable
internal fun PeriodCard(monitor: TripMonitor, id: Int) {
    var days by rememberSaveable(id) { mutableIntStateOf(7) }
    val initialToday = remember { dayLimits(System.currentTimeMillis(), 1).first() }
    val today by remember {
        flow {
            while (true) {
                emit(dayLimits(System.currentTimeMillis(), 1).first())
                kotlinx.coroutines.delay(60000)
            }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialToday)
    val limits = remember(days,today) { dayLimits(today,days) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Resumo de viagens",style = MaterialTheme.typography.titleLarge,fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1,7,30).forEach { count ->
                    FilterChip(selected = count == days, onClick = { days = count },
                        label = { Text(if (count == 1) "Hoje" else "$count dias") })
                }
            }
            key(id,limits) {
                val summary by remember(id,limits) {
                    monitor.dao.period(id,limits.first(),limits.last()).map { periodSummary(limits,it) }.flowOn(Dispatchers.Default)
                }.collectAsStateWithLifecycle(null)
                val data = summary
                if (data == null) Text("Carregando viagens…")
                else if (data.count == 0) Text("Nenhuma viagem registrada nesse período.")
                else {
                    val pt = remember { Locale.forLanguageTag("pt-BR") }
                    Text(String.format(pt, "%.1f km", data.km),style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    if (days > 1) {
                        val accent = MaterialTheme.colorScheme.primary
                        val track = MaterialTheme.colorScheme.outlineVariant
                        val max = data.days.maxOrNull()?.coerceAtLeast(.01) ?: 1.0
                        Canvas(Modifier.fillMaxWidth().height(76.dp)) {
                            val step = size.width / days
                            data.days.forEachIndexed { i,value ->
                                val h = (size.height * value / max).toFloat().coerceAtLeast(2.dp.toPx())
                                drawRoundRect(if (value==0.0) track else accent.copy(alpha=if (i==days-1) 1f else .68f),
                                    Offset((i+.1f)*step,size.height-h),Size(.8f*step,h),CornerRadius(3.dp.toPx()))
                            }
                        }
                        Text("Distância diária · hoje à direita",style=MaterialTheme.typography.labelSmall)
                    }
                    Text(String.format(pt,"%d %s  ·  %.2f L",data.count,if (data.count == 1) "viagem" else "viagens",data.liters))
                    Text(if (data.cost > 0) String.format(pt, "Combustível estimado · R$ %.2f",data.cost) else "Custo indisponível")
                    if (data.incomplete) Text("Há viagens sem custo ou consumo registrado. O total pode estar incompleto.",
                        color=MaterialTheme.colorScheme.tertiary,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
