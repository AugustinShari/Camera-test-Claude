package org.temoin

/** Banc d'essai : crée une clé de secours et l'affiche en JSON. */
object CleTest { @JvmStatic fun main(a: Array<String>) { val k = Age.generate(); println("""{"secrete":"$k","publique":"${k.recipient}"}""") } }
