package co.ke.pharmatrack.domain

/**
 * Drug utilisation review (port of packages/core/src/dur.ts): allergy
 * classes, duplicates of active prescriptions, and known interactions.
 * Checked against packages/core/fixtures/dur.json.
 */
object Dur {
    data class Interaction(val drugA: String, val drugB: String, val severity: String?, val note: String?)
    data class Warning(val type: String, val severity: String, val message: String)

    private val ALLERGY_CLASSES = mapOf(
        "penicillin" to listOf("amoxicillin", "ampicillin", "amoxiclav", "augmentin", "flucloxacillin", "penicillin"),
        "sulfa" to listOf("sulfamethoxazole", "cotrimoxazole", "septrin", "sulfadoxine"),
        "sulphur" to listOf("sulfamethoxazole", "cotrimoxazole"),
        "nsaid" to listOf("ibuprofen", "diclofenac", "naproxen", "aspirin", "brufen"),
        "nsaids" to listOf("ibuprofen", "diclofenac", "naproxen", "aspirin", "brufen"),
        "cephalosporin" to listOf("cephalexin", "ceftriaxone", "cefuroxime", "cefixime"),
    )

    fun tokens(name: String): List<String> =
        name.lowercase().replace(Regex("[0-9]+"), " ").replace(Regex("[^a-z ]"), " ").split(Regex("\\s+")).filter { it.length >= 4 }

    fun baseName(name: String): String = tokens(name).firstOrNull() ?: name.lowercase().trim()

    fun overlap(a: String, b: String) = a == b || a.contains(b) || b.contains(a)

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    fun check(newDrugNames: List<String>, allergies: String?, activeDrugNames: List<String>, interactions: List<Interaction>): List<Warning> {
        val out = mutableListOf<Warning>()
        val newDrugs = newDrugNames.map(::baseName).filter { it.isNotEmpty() }.distinct()
        if (newDrugs.isEmpty()) return out
        val terms = (allergies ?: "").lowercase().split(Regex("[,;\n/]")).map { it.trim() }.filter { it.isNotEmpty() }
        for (drug in newDrugs) {
            for (term in terms) {
                if (overlap(drug, term) || ALLERGY_CLASSES[term]?.any { overlap(drug, it) } == true) {
                    out += Warning("allergy", "severe", "Patient allergy \"$term\" — \"${cap(drug)}\" may be contraindicated"); break
                }
            }
        }
        val active = activeDrugNames.map(::baseName).filter { it.isNotEmpty() }
        for (drug in newDrugs) if (active.any { overlap(it, drug) }) out += Warning("duplicate", "moderate", "\"${cap(drug)}\" duplicates an active prescription for this patient")
        val all = (newDrugs + active).distinct()
        val seen = HashSet<String>()
        for (row in interactions) {
            val a = row.drugA.lowercase(); val b = row.drugB.lowercase()
            if (all.any { overlap(it, a) } && all.any { overlap(it, b) }) {
                if (!seen.add(listOf(a, b).sorted().joinToString("|"))) continue
                out += Warning("interaction", row.severity ?: "moderate", "${cap(a)} + ${cap(b)}: ${row.note ?: "potential interaction"}")
            }
        }
        return out
    }
}
