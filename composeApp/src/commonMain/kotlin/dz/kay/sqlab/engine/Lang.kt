package dz.kay.sqlab.engine

/**
 * Language of the engine's teaching messages (Explain, normal forms, Oracle warnings).
 * ORA-xxxxx messages themselves stay in English, as Oracle prints them by default.
 */
object Lang {
    var french = false

    /** Picks the English or French text. */
    fun m(en: String, fr: String) = if (french) fr else en
}
