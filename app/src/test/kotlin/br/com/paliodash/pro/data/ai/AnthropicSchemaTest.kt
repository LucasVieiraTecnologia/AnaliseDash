package br.com.paliodash.pro.data.ai

import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicSchemaTest {
    @Test fun everyRequiredFieldExistsInProperties() {
        val root = Anthropic.schema()
        assertFalse(root.getValue("additionalProperties").jsonPrimitive.boolean)
        val required = root.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val properties = root.getValue("properties").jsonObject
        assertEquals(properties.keys, required)
        assertTrue("confianca" in properties)
        assertFalse("pontuacao_saude" in properties)
        val confidenceEnum = properties.getValue("confianca").jsonObject
            .getValue("enum").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("BAIXA", "MEDIA", "ALTA"), confidenceEnum)

        val item = properties.getValue("anomalias_detectadas").jsonObject
            .getValue("items").jsonObject
        val itemRequired = item.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val itemProperties = item.getValue("properties").jsonObject
        assertEquals(itemProperties.keys, itemRequired)
    }

    @Test fun decodesStructuredDiagnosisWithConfidence() {
        val payload = """
            {
                "veiculo_analisado": "Palio Fire Economy 1.0 2010",
                "status": "ATENCAO",
                "confianca": "MEDIA",
                "resumo_curto": "Temperatura dentro do esperado; ajuste longo elevado.",
                "analise_mistura_combustivel": "Sem evidência conclusiva.",
                "anomalias_detectadas": [
                    {
                        "sensor": "LTFT",
                        "valor_observado": "+12%",
                        "referencia_veiculo": "±10%",
                        "gravidade": "MEDIA"
                    }
                ],
                "possiveis_causas": ["Entrada falsa de ar"],
                "proxima_acao": "Verificar mangueiras de admissão com motor frio."
            }
        """.trimIndent()
        val decoded = diagnosticJson.decodeFromString<StructuredDiagnosis>(payload)
        assertEquals(HealthStatus.ATENCAO, decoded.status)
        assertEquals(Severity.MEDIA, decoded.confianca)
        assertEquals(1, decoded.anomalias_detectadas.size)
    }

    @Test fun factoryVehiclesHaveValidIdsAndKnowledgeBases() {
        val vehicles = br.com.paliodash.pro.domain.FactoryVehicle.entries
        assertEquals(vehicles.size, vehicles.map { it.id }.toSet().size)
        assertTrue(vehicles.all { it.displacementCc > 0 && it.knowledgeBase.isNotBlank() })
        val kbFiles = java.io.File("src/main/assets/knowledge")
        for (vehicle in vehicles) {
            val file = java.io.File(kbFiles, "${vehicle.knowledgeBase}.md")
            assertTrue("Faltando base técnica ${file.path}", file.exists())
        }
    }
}
