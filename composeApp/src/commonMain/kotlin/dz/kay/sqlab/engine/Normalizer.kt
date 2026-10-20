package dz.kay.sqlab.engine

/**
 * Normal forms from functional dependencies: closures, candidate keys, a minimal cover,
 * 2NF / 3NF / BCNF checks with the dependency that breaks each one, and the 3NF synthesis.
 * Attribute names are compared case-insensitively and shown in lower case.
 */
object Normalizer {

    data class Fd(val lhs: Set<String>, val rhs: Set<String>) {
        override fun toString() = lhs.sorted().joinToString(", ") + " → " + rhs.sorted().joinToString(", ")
    }

    data class Violation(val fd: Fd, val why: String)

    data class Relation(val name: String, val attributes: List<String>, val key: Set<String>)

    data class Analysis(
        val attributes: List<String>,
        val fds: List<Fd>,
        val keys: List<Set<String>>,
        val prime: Set<String>,
        val minimalCover: List<Fd>,
        val secondNf: List<Violation>,
        val thirdNf: List<Violation>,
        val bcnf: List<Violation>,
        val decomposition: List<Relation>,
        /** Attributes used in a dependency but not listed; they are added automatically. */
        val added: List<String>,
    ) {
        val highestForm: String get() = when {
            secondNf.isNotEmpty() -> "1NF"
            thirdNf.isNotEmpty() -> "2NF"
            bcnf.isNotEmpty() -> "3NF"
            else -> "BCNF"
        }
    }

    class InputError(message: String) : Exception(message)

    private fun norm(a: String) = a.trim().trim('"').lowercase()
    private fun list(s: String) = s.split(',', ' ', ';').map { norm(it) }.filter { it.isNotEmpty() }

    /** Parses "a, b -> c, d" lines (→ and => also work). Blank lines and -- comments are skipped. */
    fun parseFds(text: String): List<Fd> = text.lines().mapIndexedNotNull { i, raw ->
        val line = raw.substringBefore("--").trim()
        if (line.isEmpty()) return@mapIndexedNotNull null
        val parts = line.split("->", "→", "=>")
        if (parts.size != 2) throw InputError(Lang.m("Line ${i + 1}: write a dependency as  a, b -> c  (one arrow).", "Ligne ${i + 1} : écrivez une dépendance sous la forme  a, b -> c  (une seule flèche)."))
        val lhs = list(parts[0]).toSet(); val rhs = list(parts[1]).toSet()
        if (lhs.isEmpty() || rhs.isEmpty()) throw InputError(Lang.m("Line ${i + 1}: both sides of the arrow need at least one attribute.", "Ligne ${i + 1} : chaque côté de la flèche doit avoir au moins un attribut."))
        Fd(lhs, rhs)
    }

    fun closure(attrs: Set<String>, fds: List<Fd>): Set<String> {
        val c = attrs.toMutableSet()
        var changed = true
        while (changed) {
            changed = false
            for (f in fds) if (c.containsAll(f.lhs) && !c.containsAll(f.rhs)) { c += f.rhs; changed = true }
        }
        return c
    }

    fun analyse(attributesText: String, fdText: String): Analysis {
        val fds = parseFds(fdText)
        val listed = list(attributesText).distinct()
        val inFds = fds.flatMap { it.lhs + it.rhs }.distinct()
        val added = inFds.filter { it !in listed }
        val all = (listed + added)
        if (all.isEmpty()) throw InputError(Lang.m("List the attributes of the relation, for example: num_cmd, date_cmd, num_cli", "Listez les attributs de la relation, par exemple : num_cmd, date_cmd, num_cli"))
        if (all.size > 16) throw InputError(Lang.m("Up to 16 attributes, please: split the relation first.", "16 attributs au maximum : découpez d'abord la relation."))
        val universe = all.toSet()

        val keys = candidateKeys(universe, fds)
        val prime = keys.flatten().toSet()
        val cover = minimalCover(fds)

        // 2NF: a non-prime attribute depends on part of a key
        val second = ArrayList<Violation>()
        for (k in keys) if (k.size > 1) for (part in subsets(k).filter { it.isNotEmpty() && it.size < k.size }) {
            val dep = (closure(part, fds) - part).filter { it !in prime }.toSet()
            if (dep.isNotEmpty() && second.none { it.fd.lhs == part })
                second += Violation(Fd(part, dep), Lang.m(
                    "${names(dep)} depend${if (dep.size == 1) "s" else ""} on ${names(part)} alone, which is only part of the key (${names(k)}).",
                    "${names(dep)} dépend${if (dep.size == 1) "" else "ent"} seulement de ${names(part)}, qui n'est qu'une partie de la clé (${names(k)})."))
        }
        // 3NF: X → A with X not a superkey and A not prime
        val third = cover.filter { f -> closure(f.lhs, fds) != universe && f.rhs.any { it !in prime } }.map { f ->
            val nonPrime = f.rhs.filter { it !in prime }.toSet()
            Violation(f, Lang.m(
                "${names(f.lhs)} is not a key, and ${names(nonPrime)} ${if (nonPrime.size == 1) "is" else "are"} not part of a key" +
                    if (second.none { it.fd.lhs == f.lhs }) " (a transitive dependency through ${names(f.lhs)})." else ".",
                "${names(f.lhs)} n'est pas une clé, et ${names(nonPrime)} ne ${if (nonPrime.size == 1) "fait" else "font"} pas partie d'une clé" +
                    if (second.none { it.fd.lhs == f.lhs }) " (dépendance transitive via ${names(f.lhs)})." else "."))
        }
        // BCNF: every determinant must be a superkey
        val bc = cover.filter { f -> closure(f.lhs, fds) != universe }.map { f ->
            Violation(f, Lang.m("${names(f.lhs)} determines ${names(f.rhs)} but is not a key.", "${names(f.lhs)} détermine ${names(f.rhs)} mais n'est pas une clé."))
        }

        return Analysis(all, fds, keys, prime, cover, second, third, bc, synthesize(universe, cover, keys), added)
    }

    private fun names(s: Set<String>) = s.sorted().joinToString(", ")

    private fun subsets(s: Set<String>): List<Set<String>> {
        val items = s.sorted()
        return (0 until (1 shl items.size)).map { m -> items.filterIndexed { i, _ -> m and (1 shl i) != 0 }.toSet() }
    }

    /** Minimal keys, searched from the attributes that must be in every key. */
    fun candidateKeys(universe: Set<String>, fds: List<Fd>): List<Set<String>> {
        val onRight = fds.flatMap { it.rhs }.toSet()
        val onLeft = fds.flatMap { it.lhs }.toSet()
        val core = universe.filter { it !in onRight }.toSet()          // never determined: in every key
        if (closure(core, fds) == universe) return listOf(core)
        val optional = universe.filter { it in onLeft && it in onRight }.sorted()  // may or may not be in a key
        val keys = ArrayList<Set<String>>()
        for (size in 1..optional.size) {
            for (combo in combinations(optional, size)) {
                val cand = core + combo
                if (keys.any { cand.containsAll(it) }) continue
                if (closure(cand, fds) == universe) keys += cand
            }
        }
        return keys.ifEmpty { listOf(universe) }
    }

    private fun combinations(items: List<String>, k: Int): Sequence<Set<String>> = sequence {
        val idx = IntArray(k) { it }
        if (k > items.size) return@sequence
        while (true) {
            yield(idx.map { items[it] }.toSet())
            var i = k - 1
            while (i >= 0 && idx[i] == items.size - k + i) i--
            if (i < 0) break
            idx[i]++
            for (j in i + 1 until k) idx[j] = idx[j - 1] + 1
        }
    }

    /** Single attribute on the right, no extra attribute on the left, no redundant dependency. */
    fun minimalCover(fds: List<Fd>): List<Fd> {
        var g = fds.flatMap { f -> f.rhs.filter { it !in f.lhs }.map { Fd(f.lhs, setOf(it)) } }.distinct().toMutableList()
        g = g.map { f ->
            var lhs = f.lhs
            for (a in f.lhs.sorted()) if (lhs.size > 1 && f.rhs.first() in closure(lhs - a, g)) lhs = lhs - a
            Fd(lhs, f.rhs)
        }.distinct().toMutableList()
        for (f in g.toList()) if (f.rhs.first() in closure(f.lhs, g - f)) g.remove(f)
        // group by determinant for display: a → b, c
        return g.groupBy { it.lhs }.map { (lhs, l) -> Fd(lhs, l.flatMap { it.rhs }.toSet()) }
    }

    /** 3NF synthesis: one relation per determinant, plus a key relation if none contains a key. */
    fun synthesize(universe: Set<String>, cover: List<Fd>, keys: List<Set<String>>): List<Relation> {
        val rels = cover.map { f -> (f.lhs + f.rhs) to f.lhs }.toMutableList()
        // drop relations contained in another one
        val kept = rels.filter { (attrs, _) -> rels.none { (other, _) -> other != attrs && other.containsAll(attrs) } }.distinctBy { it.first }.toMutableList()
        if (keys.isNotEmpty() && kept.none { (attrs, _) -> keys.any { attrs.containsAll(it) } }) kept += keys.first() to keys.first()
        // attributes in no dependency at all go with the key
        val covered = kept.flatMap { it.first }.toSet()
        val loose = universe - covered
        if (loose.isNotEmpty()) {
            val i = kept.indexOfFirst { (attrs, _) -> keys.any { attrs.containsAll(it) } }
            if (i >= 0) kept[i] = (kept[i].first + loose) to kept[i].second else kept += (keys.first() + loose) to keys.first()
        }
        return kept.mapIndexed { i, (attrs, key) ->
            val ordered = key.sorted() + (attrs - key).sorted()
            Relation("R${i + 1}", ordered, key)
        }
    }
}
