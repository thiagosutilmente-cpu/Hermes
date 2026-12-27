package com.example.merge

/**
 * Regras de leitura da lista da 99 como DADOS (build 3.2.5 — regras remotas).
 *
 * Até a 3.2.4, as regras do leitor (marcadores do portão S2, âncoras de cartão,
 * palavras de estabelecimento, padrões de valor/distância/bônus e formatos de
 * endereço) viviam embutidas em [ListScreenRead99]. Como o app da 99 muda o
 * layout ~a cada 2 semanas (pesquisa de certeza, R7), corrigir o leitor exigia
 * APK novo. Agora as MESMAS regras existem como documento versionado no
 * servidor: o app baixa, VALIDA o esquema com rigor e aplica — sem nunca
 * executar conteúdo da regra como código (só compara textos e padrões).
 *
 * Garantias:
 * - [ReaderRulesCodec.parse] é estrito: chaves exatas, tipos exatos, tetos de
 *   tamanho em tudo, padrões que precisam compilar. Qualquer desvio => null
 *   (a regra embutida assume, comportamento idêntico ao de hoje).
 * - A regra embutida [ReaderRules.builtin99] e o documento-semente do servidor
 *   são o MESMO conteúdo (list99-v1) — a equivalência é provada por teste.
 * - Regra marcada `revoked` no servidor = kill switch: o app volta à embutida.
 *
 * Este arquivo é puro (sem Android) para ser testável em JVM.
 */

/** Conjunto de regras de leitura (só dados: textos, listas, padrões, limites). */
data class ListReadRules(
    val app: String,
    val version: String,
    val revoked: Boolean,
    // Portão S2
    val gateHeaderMarker: String,
    val gateTabMarker: String,
    val gateClassicAnchor: String,
    val gateVariantAnchors: List<String>,
    // Marcadores do ESTADO VAZIO da lista (ex.: "Não há rotas disponíveis…"
    // do iFood). Opcionais no documento remoto: ausência = lista vazia
    // (documentos v1 seguem válidos). Calibração de campo, 27/12/2026.
    val gateEmptyStateMarkers: List<String> = emptyList(),
    val anchors: List<String>,
    val variantMinFullAddresses: Int,
    // Cartão S4
    val maxCardTexts: Int,
    val valuePattern: String,
    val kmPattern: String,
    val metersPattern: String,
    val bonusPatterns: List<String>,
    val valuePick: String,
    val distanceTotalLabel: String,
    val nameKeywords: List<String>,
    val nonNameMarkers: List<String>,
    // Formatos de endereço (o juiz de endereço completo, parametrizado)
    val streetTypes: List<String>,
    val addressMinLength: Int,
    val addressMaxLength: Int,
    val numberAfterCommaPattern: String,
    val numberAtEndPattern: String,
    val notAddressPattern: String
) {
    companion object {
        const val VALUE_PICK_MAX_NON_BONUS = "max_non_bonus"
    }
}

/**
 * Mini-parser JSON estrito (objetos, listas, textos, números, booleanos, null).
 * Rejeita: conteúdo após o documento, chaves duplicadas, caracteres de controle
 * sem escape e qualquer malformação. Objetos viram Map<String, Any?>.
 */
object MiniJson {
    fun parse(raw: String): Any? {
        val p = Parser(raw)
        p.skipWs()
        val v = p.value() ?: return null
        p.skipWs()
        return if (p.atEnd()) v else null
    }

    private class Parser(private val s: String) {
        var i = 0
        fun atEnd(): Boolean = i >= s.length
        fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun value(): Any? {
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.regionMatches(i, word, 0, word.length)) return null
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?>? {
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                skipWs()
                if (i >= s.length || s[i] != '"') return null
                val k = str() ?: return null
                if (out.containsKey(k)) return null // chave duplicada: rejeita
                skipWs()
                if (i >= s.length || s[i] != ':') return null
                i++
                skipWs()
                // Distinguir "valor null" de "erro": value() devolve null nos dois
                // casos; só é valor válido se o texto na posição era o literal null.
                val before = i
                val v = value()
                if (v == null && !wasNullLiteral(before)) return null
                out[k] = v
                skipWs()
                if (i >= s.length) return null
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return out }
                    else -> return null
                }
            }
        }

        private fun wasNullLiteral(pos: Int): Boolean =
            s.regionMatches(pos, "null", 0, 4)

        private fun arr(): List<Any?>? {
            i++ // [
            val out = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                skipWs()
                val before = i
                val v = value()
                if (v == null && !wasNullLiteral(before)) return null
                out.add(v)
                skipWs()
                if (i >= s.length) return null
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return out }
                    else -> return null
                }
            }
        }

        private fun str(): String? {
            i++ // "
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '"' -> { i++; return sb.toString() }
                    c == '\\' -> {
                        i++
                        if (i >= s.length) return null
                        when (s[i]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 >= s.length) return null
                                val hex = s.substring(i + 1, i + 5)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                        i++
                    }
                    c.code < 0x20 -> return null // controle sem escape: rejeita
                    else -> { sb.append(c); i++ }
                }
            }
            return null
        }

        private fun num(): Double? {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            if (i < s.length && s[i] == '.') {
                i++
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i == start) return null
            return s.substring(start, i).toDoubleOrNull()
        }
    }
}

/**
 * Validador do documento de regras. Estrito por desenho: o documento remoto é
 * tratado como entrada não confiável — qualquer campo fora do contrato
 * derruba o documento inteiro (nunca "meio aplica").
 */
object ReaderRulesCodec {

    const val MAX_DOC_CHARS = 32_768
    private val VERSION_RE = Regex("""^list99-v[0-9]{1,4}$""")

    // Formato de versão por app: cada app tem seu prefixo de regra
    // (99 = list99-vN; iFood = ifoodlist-vN). App sem formato conhecido
    // => documento rejeitado (nunca "meio aplica").
    private val VERSION_RE_BY_APP: Map<String, Regex> = mapOf(
        "99" to VERSION_RE,
        "ifood" to Regex("""^ifoodlist-v[0-9]{1,4}$""")
    )

    /** Ponto de entrada por texto cru (cache local / testes). */
    fun parse(raw: String, expectedApp: String = "99"): ListReadRules? {
        if (raw.length > MAX_DOC_CHARS) return null
        val root = MiniJson.parse(raw) ?: return null
        return fromValue(root, expectedApp)
    }

    /** Ponto de entrada por valor já parseado (resposta do servidor). */
    fun fromValue(root: Any?, expectedApp: String = "99"): ListReadRules? {
        val doc = root as? Map<*, *> ?: return null
        if (!exactKeys(doc, setOf("app", "version", "revoked", "gate", "card", "address"))) return null
        val app = doc["app"] as? String ?: return null
        if (app != expectedApp) return null
        val version = doc["version"] as? String ?: return null
        val versionRe = VERSION_RE_BY_APP[expectedApp] ?: return null
        if (!versionRe.matches(version)) return null
        val revoked = doc["revoked"] as? Boolean ?: return null

        val gate = doc["gate"] as? Map<*, *> ?: return null
        // "empty_state_markers" é OPCIONAL (ifoodlist-v2): documento sem a
        // chave vale como lista vazia — list99-v1/ifoodlist-v1 seguem válidos,
        // sem bump forçado. Qualquer outra chave fora do contrato: rejeita.
        val gateRequired = setOf("header_marker", "tab_marker", "classic_anchor", "variant_anchors", "anchors", "variant_min_full_addresses")
        val gateKeys = gate.keys.map { it as? String ?: return null }.toSet()
        if (!gateKeys.containsAll(gateRequired) || (gateKeys - gateRequired).any { it != "empty_state_markers" }) return null
        val emptyStateMarkers = if ("empty_state_markers" in gateKeys) {
            strList(gate, "empty_state_markers", 0, 4, 60) ?: return null
        } else {
            emptyList()
        }
        val header = str(gate, "header_marker", 1, 60) ?: return null
        val tab = str(gate, "tab_marker", 1, 60) ?: return null
        val classicAnchor = str(gate, "classic_anchor", 1, 60) ?: return null
        val variantAnchors = strList(gate, "variant_anchors", 1, 8, 60) ?: return null
        val anchors = strList(gate, "anchors", 1, 8, 60) ?: return null
        if (classicAnchor !in anchors) return null
        val variantMin = intIn(gate, "variant_min_full_addresses", 1, 4) ?: return null

        val card = doc["card"] as? Map<*, *> ?: return null
        if (!exactKeys(card, setOf("max_texts", "value_pattern", "km_pattern", "meters_pattern", "bonus_patterns", "value_pick", "distance_total_label", "name_keywords", "non_name_markers"))) return null
        val maxTexts = intIn(card, "max_texts", 5, 60) ?: return null
        val valuePattern = pattern(card, "value_pattern") ?: return null
        val kmPattern = pattern(card, "km_pattern") ?: return null
        val metersPattern = pattern(card, "meters_pattern") ?: return null
        val bonusPatterns = strList(card, "bonus_patterns", 1, 6, 300) ?: return null
        if (!bonusPatterns.all { compiles(it) }) return null
        val valuePick = str(card, "value_pick", 1, 30) ?: return null
        if (valuePick != ListReadRules.VALUE_PICK_MAX_NON_BONUS) return null
        val totalLabel = str(card, "distance_total_label", 1, 20) ?: return null
        val nameKeywords = strList(card, "name_keywords", 1, 40, 40) ?: return null
        val nonName = strList(card, "non_name_markers", 1, 20, 40) ?: return null

        val address = doc["address"] as? Map<*, *> ?: return null
        if (!exactKeys(address, setOf("street_types", "min_length", "max_length", "number_after_comma_pattern", "number_at_end_pattern", "not_address_pattern"))) return null
        val streetTypes = strList(address, "street_types", 3, 30, 20) ?: return null
        val minLen = intIn(address, "min_length", 1, 50) ?: return null
        val maxLen = intIn(address, "max_length", 50, 300) ?: return null
        if (minLen >= maxLen) return null
        val numComma = pattern(address, "number_after_comma_pattern", 200) ?: return null
        val numEnd = pattern(address, "number_at_end_pattern", 200) ?: return null
        val notAddress = pattern(address, "not_address_pattern", 200) ?: return null

        return ListReadRules(
            app = app,
            version = version,
            revoked = revoked,
            gateHeaderMarker = header,
            gateTabMarker = tab,
            gateClassicAnchor = classicAnchor,
            gateVariantAnchors = variantAnchors,
            gateEmptyStateMarkers = emptyStateMarkers,
            anchors = anchors,
            variantMinFullAddresses = variantMin,
            maxCardTexts = maxTexts,
            valuePattern = valuePattern,
            kmPattern = kmPattern,
            metersPattern = metersPattern,
            bonusPatterns = bonusPatterns,
            valuePick = valuePick,
            distanceTotalLabel = totalLabel,
            nameKeywords = nameKeywords,
            nonNameMarkers = nonName,
            streetTypes = streetTypes,
            addressMinLength = minLen,
            addressMaxLength = maxLen,
            numberAfterCommaPattern = numComma,
            numberAtEndPattern = numEnd,
            notAddressPattern = notAddress
        )
    }

    private fun exactKeys(m: Map<*, *>, expected: Set<String>): Boolean =
        m.keys.all { it is String } && m.keys.map { it as String }.toSet() == expected

    private fun str(m: Map<*, *>, key: String, min: Int, max: Int): String? {
        val v = m[key] as? String ?: return null
        val t = v.trim()
        return if (t.length in min..max && t == v) v else null
    }

    private fun strList(m: Map<*, *>, key: String, minItems: Int, maxItems: Int, maxItemLen: Int): List<String>? {
        val v = m[key] as? List<*> ?: return null
        if (v.size !in minItems..maxItems) return null
        val out = ArrayList<String>(v.size)
        for (item in v) {
            val s = item as? String ?: return null
            if (s.isBlank() || s.length > maxItemLen) return null
            out.add(s)
        }
        return out
    }

    private fun intIn(m: Map<*, *>, key: String, min: Int, max: Int): Int? {
        val v = m[key] as? Double ?: return null
        if (v % 1.0 != 0.0) return null
        val i = v.toInt()
        return if (i in min..max) i else null
    }

    private fun pattern(m: Map<*, *>, key: String, maxLen: Int = 300): String? {
        val v = m[key] as? String ?: return null
        if (v.isEmpty() || v.length > maxLen) return null
        return if (compiles(v)) v else null
    }

    private fun compiles(p: String): Boolean =
        try { Regex(p); true } catch (_: Exception) { false }
}

/** Regra embutida + documento-semente: UM conteúdo só (list99-v1). */
object ReaderRules {

    const val BUILTIN_VERSION = "list99-v1"

    /**
     * Documento-semente: é EXATAMENTE o que o servidor publica como primeira
     * regra remota e o que [builtin99] carrega. Se um divergir do outro, o
     * teste de equivalência quebra — de propósito.
     */
    const val SEED_JSON = """{
  "app": "99",
  "version": "list99-v1",
  "revoked": false,
  "gate": {
    "header_marker": "solicitacoes",
    "tab_marker": "entregas",
    "classic_anchor": "aceitar este pedido",
    "variant_anchors": ["pegar pedido", "aceitar pedido"],
    "anchors": ["aceitar este pedido", "pegar pedido", "aceitar pedido"],
    "variant_min_full_addresses": 2
  },
  "card": {
    "max_texts": 30,
    "value_pattern": "(?:r\\$|brl)\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)",
    "km_pattern": "([0-9]+[.,]?[0-9]*)\\s*(?:km|quilometros)",
    "meters_pattern": "([0-9]+)\\s*(?:m|metros)(?!\\w)",
    "bonus_patterns": [
      "inclui\\s+r\\$\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)\\s*de\\s+bonus",
      "bonus\\s+de\\s+r\\$\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"
    ],
    "value_pick": "max_non_bonus",
    "distance_total_label": "total",
    "name_keywords": ["Restaurante", "Lanches", "Burger", "Shopping", "Pizzaria", "Mercado", "Pão de Açúcar", "Carrefour", "Farmácia", "Farmacia", "Drogaria", "Drogasil", "Raia", "Lalamove", "Flash", "Encomenda", "Passageiro", "Outback", "Madero", "Habib"],
    "non_name_markers": ["solicitacoes", "corridas", "entregas", "entrega food", "99food"]
  },
  "address": {
    "street_types": ["rua", "r.", "avenida", "av.", "av", "alameda", "al.", "travessa", "tv.", "praça", "praca", "rodovia", "estrada", "largo", "viela"],
    "min_length": 8,
    "max_length": 140,
    "number_after_comma_pattern": ",\\s*\\d{1,6}\\b",
    "number_at_end_pattern": "\\s\\d{1,6}\\s*$",
    "not_address_pattern": "(r\\$|\\bkm\\b|\\bmin\\b|%)"
  }
}"""

    /** Regra embutida no APK — os mesmos valores da list99-v1 original, campo a campo. */
    fun builtin99(): ListReadRules = ListReadRules(
        app = "99",
        version = BUILTIN_VERSION,
        revoked = false,
        gateHeaderMarker = "solicitacoes",
        gateTabMarker = "entregas",
        gateClassicAnchor = "aceitar este pedido",
        gateVariantAnchors = listOf("pegar pedido", "aceitar pedido"),
        anchors = listOf("aceitar este pedido", "pegar pedido", "aceitar pedido"),
        variantMinFullAddresses = 2,
        maxCardTexts = 30,
        valuePattern = """(?:r\$|brl)\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)""",
        kmPattern = """([0-9]+[.,]?[0-9]*)\s*(?:km|quilometros)""",
        metersPattern = """([0-9]+)\s*(?:m|metros)(?!\w)""",
        bonusPatterns = listOf(
            """inclui\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)\s*de\s+bonus""",
            """bonus\s+de\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"""
        ),
        valuePick = ListReadRules.VALUE_PICK_MAX_NON_BONUS,
        distanceTotalLabel = "total",
        nameKeywords = listOf(
            "Restaurante", "Lanches", "Burger", "Shopping", "Pizzaria", "Mercado",
            "Pão de Açúcar", "Carrefour", "Farmácia", "Farmacia", "Drogaria", "Drogasil",
            "Raia", "Lalamove", "Flash", "Encomenda", "Passageiro", "Outback", "Madero", "Habib"
        ),
        nonNameMarkers = listOf("solicitacoes", "corridas", "entregas", "entrega food", "99food"),
        streetTypes = listOf(
            "rua", "r.", "avenida", "av.", "av", "alameda", "al.", "travessa", "tv.",
            "praça", "praca", "rodovia", "estrada", "largo", "viela"
        ),
        addressMinLength = 8,
        addressMaxLength = 140,
        numberAfterCommaPattern = """,\s*\d{1,6}\b""",
        numberAtEndPattern = """\s\d{1,6}\s*$""",
        notAddressPattern = """(r\$|\bkm\b|\bmin\b|%)"""
    )

    // ------------------------------------------------------------------
    // iFood — "Rotas Disponíveis" (build 3.2.6, regras ifoodlist-v1)
    // ------------------------------------------------------------------

    const val BUILTIN_VERSION_IFOOD = "ifoodlist-v2"

    /**
     * Documento-semente do iFood: EXATAMENTE o que o servidor publica como
     * primeira regra remota do iFood (seed via endpoint admin) e o que
     * [builtinIfood] carrega. Desenho (estudo das telas de lista, Parte 1.2):
     * - portão = título "Rotas Disponíveis" (nó exato: header e tab são o
     *   mesmo marcador — a tela não tem abas; o título É a identidade dela)
     *   + âncora do cartão "escolher rota" (ou marcador positivo do iFood);
     * - padrões de valor/km/bônus e o juiz de endereço são os mesmos da 99
     *   (formatos brasileiros universais); o que muda é o portão e os selos.
     */
    const val SEED_JSON_IFOOD = """{
  "app": "ifood",
  "version": "ifoodlist-v2",
  "revoked": false,
  "gate": {
    "header_marker": "rotas disponiveis",
    "tab_marker": "rotas disponiveis",
    "classic_anchor": "escolher rota",
    "variant_anchors": ["escolher rota"],
    "empty_state_markers": ["nao ha rotas disponiveis"],
    "anchors": ["escolher rota"],
    "variant_min_full_addresses": 2
  },
  "card": {
    "max_texts": 30,
    "value_pattern": "(?:r\\$|brl)\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)",
    "km_pattern": "([0-9]+[.,]?[0-9]*)\\s*(?:km|quilometros)",
    "meters_pattern": "([0-9]+)\\s*(?:m|metros)(?!\\w)",
    "bonus_patterns": [
      "inclui\\s+r\\$\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)\\s*de\\s+bonus",
      "bonus\\s+de\\s+r\\$\\s*([0-9]{1,3}(?:\\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"
    ],
    "value_pick": "max_non_bonus",
    "distance_total_label": "total",
    "name_keywords": ["Restaurante", "Lanches", "Burger", "Shopping", "Pizzaria", "Mercado", "Pão de Açúcar", "Carrefour", "Farmácia", "Farmacia", "Drogaria", "Drogasil", "Raia", "Lalamove", "Flash", "Encomenda", "Passageiro", "Outback", "Madero", "Habib"],
    "non_name_markers": ["rotas disponiveis", "escolher rota"]
  },
  "address": {
    "street_types": ["rua", "r.", "avenida", "av.", "av", "alameda", "al.", "travessa", "tv.", "praça", "praca", "rodovia", "estrada", "largo", "viela"],
    "min_length": 8,
    "max_length": 140,
    "number_after_comma_pattern": ",\\s*\\d{1,6}\\b",
    "number_at_end_pattern": "\\s\\d{1,6}\\s*$",
    "not_address_pattern": "(r\\$|\\bkm\\b|\\bmin\\b|%)"
  }
}"""

    /** Regra embutida do iFood no APK — os mesmos valores da ifoodlist-v2, campo a campo. */
    fun builtinIfood(): ListReadRules = ListReadRules(
        app = "ifood",
        version = BUILTIN_VERSION_IFOOD,
        revoked = false,
        gateHeaderMarker = "rotas disponiveis",
        gateTabMarker = "rotas disponiveis",
        gateClassicAnchor = "escolher rota",
        gateVariantAnchors = listOf("escolher rota"),
        gateEmptyStateMarkers = listOf("nao ha rotas disponiveis"),
        anchors = listOf("escolher rota"),
        variantMinFullAddresses = 2,
        maxCardTexts = 30,
        valuePattern = """(?:r\$|brl)\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)""",
        kmPattern = """([0-9]+[.,]?[0-9]*)\s*(?:km|quilometros)""",
        metersPattern = """([0-9]+)\s*(?:m|metros)(?!\w)""",
        bonusPatterns = listOf(
            """inclui\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)\s*de\s+bonus""",
            """bonus\s+de\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"""
        ),
        valuePick = ListReadRules.VALUE_PICK_MAX_NON_BONUS,
        distanceTotalLabel = "total",
        nameKeywords = listOf(
            "Restaurante", "Lanches", "Burger", "Shopping", "Pizzaria", "Mercado",
            "Pão de Açúcar", "Carrefour", "Farmácia", "Farmacia", "Drogaria", "Drogasil",
            "Raia", "Lalamove", "Flash", "Encomenda", "Passageiro", "Outback", "Madero", "Habib"
        ),
        nonNameMarkers = listOf("rotas disponiveis", "escolher rota"),
        streetTypes = listOf(
            "rua", "r.", "avenida", "av.", "av", "alameda", "al.", "travessa", "tv.",
            "praça", "praca", "rodovia", "estrada", "largo", "viela"
        ),
        addressMinLength = 8,
        addressMaxLength = 140,
        numberAfterCommaPattern = """,\s*\d{1,6}\b""",
        numberAtEndPattern = """\s\d{1,6}\s*$""",
        notAddressPattern = """(r\$|\bkm\b|\bmin\b|%)"""
    )
}
