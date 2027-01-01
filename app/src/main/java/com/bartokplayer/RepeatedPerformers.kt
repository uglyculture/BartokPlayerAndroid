package com.bartokplayer

/**
 * Whoever performs in the whole programme is named once, above the works, and not at each work again.
 *
 * - A performer is left out at the works only if every single work names them. Somebody missing at even
 *   one work stays at all the others, so what is left out is always true of the whole list.
 * - They must stand above the works. In a finished programme they are added there if they don't.
 * - Where somebody does something else than usual (the conductor also plays the piano), they are named.
 * - What is said about the others at a work stays: "Várjon Dénes (zongora)".
 *
 * This is only about what is shown. The search and the stored works keep every name.
 */
object RepeatedPerformers {
    data class Shown(val details: ProgramDetails, val separators: List<Separator>)

    /** Somebody named at a work: [text] is how, [role] is what they do, empty if that isn't said. */
    private data class Named(val text: String, val name: String, val role: String, val inside: String)

    /** Not within "Ének- és Szimfonikus Zenekar" or "Rádió és Televízió Zenekara". */
    private val BETWEEN = Regex("""[,;\n]|(?<!-|Rádió)\s+és\s+(?=(?:az?\s+)?\p{Lu})""")
    private val ROLE_FIRST = Regex("""(vezényel|vez\.|karmester|km\.|közreműködik|előadja|[\p{Ll} .]+(?=:))\s*:?\s*(.*\p{Lu}.*)""")
    private val ROLE_AFTER = Regex("""\s+[–—-]\s+|,\s*""")
    private val NO_ROLE = setOf("km.", "kozremukodik", "eloadja")
    private val ARTICLE = Regex("""^az?\s+(?=\p{Lu})""", RegexOption.IGNORE_CASE)

    fun hide(details: ProgramDetails, separators: List<Separator>, finished: Boolean): Shown {
        val unchanged = Shown(details, separators)
        val heading = details.performance.filter { it.role != SearchRole.VENUE }.flatMap { it.names }.map { key(it.name) }.toSet()

        // What was announced on air names everybody. Descriptions often name only the soloists.
        val heard = separators.map { it.detail }.takeIf { all -> all.any { it.isNotBlank() } }
        val works = (heard ?: details.works.flatMap(::namedIn)).map { read(it).associateBy { n -> person(n, heading) } }
        val everywhere = works.map { it.keys }.reduceOrNull { all, one -> all intersect one }.orEmpty()
        if (everywhere.isEmpty()) return unchanged

        // The first work alone doesn't tell who else is still to come.
        val complete = finished || heard == null
        if (works.size == 1 && !complete && !everywhere.containsAll(heading)) return unchanged

        val added = if (complete && works.size > 1) everywhere - heading else emptySet()
        val usual = (everywhere intersect heading + added).associateWith { who ->
            works.map { it.getValue(who).role }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        }
        if (usual.isEmpty()) return unchanged

        fun rest(performers: String): String {
            val named = read(performers)
            val kept = named.filterNot { n ->
                val role = usual[person(n, heading)]
                role != null && (n.role.isEmpty() || n.role.startsWith(role) && " " !in n.role.removePrefix(role) || role.startsWith(n.role))
            }
            return if (kept.size == named.size) performers else kept.joinToString(if (kept.any { "," in it.text }) "; " else ", ") { it.text }
        }
        return Shown(
            details.copy(
                performance = withAdded(details.performance, added.map { who ->
                    val named = works.first().getValue(who)
                    // The members of a "Trió (X, Y)" that stand above needn't be repeated either.
                    if (who == key(named.name) && named.inside.any { it.isUpperCase() }) named.copy(inside = "") else named
                }),
                works = details.works.map { work ->
                    work.copy(performers = rest(work.performers), parts = work.parts.map { it.copy(performers = rest(it.performers)) })
                }
            ),
            separators.map { it.copy(detail = rest(it.detail)) }
        )
    }

    /** The performers of a work, or of each of its parts if they are given there. */
    private fun namedIn(work: ListedWork): List<String> =
        if (work.parts.all { it.performers.isBlank() }) listOf(work.performers)
        else work.parts.map { "${work.performers}, ${it.performers}" }

    private fun withAdded(lines: List<CreditLine>, added: List<Named>): List<CreditLine> {
        val (conductors, others) = added.partition { it.role == "vezenyel" }
        fun add(to: List<CreditLine>, label: String, role: SearchRole, who: List<CreditLine.Name>, atStart: Boolean) = when {
            who.isEmpty() -> to
            to.any { it.label == label } -> to.map { if (it.label == label) it.copy(names = it.names + who) else it }
            atStart -> listOf(CreditLine(label, role, who)) + to
            else -> to.toMutableList().apply { add(count { it.role == SearchRole.CONDUCTOR }, CreditLine(label, role, who)) }
        }
        val withConductors = add(lines, "Vezényel", SearchRole.CONDUCTOR, conductors.map { CreditLine.Name(it.name) }, atStart = true)
        return add(withConductors, "Közreműködik", SearchRole.PERFORMER, others.map { CreditLine.Name(it.name, it.inside) }, atStart = false)
    }

    /** The same for "A Római Rádió és Televízió Zenekara" and "Római Rádió, Televízió Zenekara". */
    private fun key(name: String) =
        foldName(name.trim().replace(ARTICLE, "")).replace(Regex(""",|\s+es(?=\s)"""), "").replace(Regex("""\s+"""), " ")

    /** Descriptions often give only the surname of somebody they have named in full above. */
    private fun person(named: Named, heading: Set<String>): String {
        val name = key(named.name)
        val known = if (" " in name) name else heading.filter { name in it.split(" ") }.singleOrNull() ?: name
        // "Trió (X, Y)": the members count as said only if they stand above, too.
        val members = if (named.inside.none { it.isUpperCase() }) emptyList() else read(named.inside).map { key(it.name) }
        return if (heading.containsAll(members)) known else "$known (${foldName(named.inside)})"
    }

    /** "X (zongora), Y – hegedű; Z Zenekar, vezényel: W" one by one. */
    private fun read(performers: String): List<Named> {
        val pieces = mutableListOf<String>()
        var from = 0
        for (between in BETWEEN.findAll(performers)) {
            val before = performers.substring(0, between.range.first)
            if (between.range.first < from || before.count { it == '(' } > before.count { it == ')' }) continue
            pieces += performers.substring(from, between.range.first)
            from = between.range.last + 1
        }
        pieces += performers.substring(from)

        val texts = mutableListOf<String>()
        for (piece in pieces.map { it.trim() }.filter { it.isNotEmpty() }) {
            // "X, zongora": what has no capital letter is what the one before does.
            if (piece.none { it.isUpperCase() } && texts.isNotEmpty()) texts[texts.lastIndex] += ", $piece" else texts += piece
        }
        return texts.map { text ->
            val first = ROLE_FIRST.matchEntire(text)
            val whole = first?.groupValues?.get(2) ?: text
            val inside = whole.substringAfter("(", "").substringBeforeLast(")")
            val parts = whole.replace(Regex("""\(.*\)"""), "").trim().split(ROLE_AFTER, limit = 2)
            val role = foldName(first?.groupValues?.get(1) ?: parts.getOrNull(1) ?: inside.takeIf { i -> i.none { it.isUpperCase() } }.orEmpty()).trim()
            Named(
                text, parts[0].trim(),
                role = when (role) { in NO_ROLE -> ""; "vez.", "karmester" -> "vezenyel"; else -> role },
                inside = inside.ifEmpty { parts.getOrNull(1).orEmpty() }
            )
        }
    }
}
