package com.startips.xmusic.data.car

import java.util.Locale

private val WY_PARAM_REGEX = Regex("""([?&]param=)(\d+)y(\d+)""", RegexOption.IGNORE_CASE)
private val TX_SIZE_REGEX = Regex("""(T00[12]R)(\d+)x(\d+)(M000)""", RegexOption.IGNORE_CASE)
private val KG_SIZE_REGEX = Regex("""/(?:\{size\}|100|120|150|200|240)/""", RegexOption.IGNORE_CASE)
private val KW_SIZE_REGEX = Regex("""(/star/albumcover/)(?:120|240|300)(/)""", RegexOption.IGNORE_CASE)

// Upgrades known music-platform thumbnail URLs to high-resolution album covers when available.
internal fun resolveHdAlbumArtUrl(url: String?, targetPx: Int = 800): String? {
  val raw = url?.trim()
  if (raw.isNullOrEmpty()) return raw
  val lower = raw.lowercase(Locale.ROOT)
  return when {
    "music.126.net" in lower -> {
      WY_PARAM_REGEX.replace(raw) { m ->
        val cur = m.groupValues[2].toIntOrNull() ?: 0
        if (cur < targetPx) "${m.groupValues[1]}${targetPx}y${targetPx}" else m.value
      }
    }
    "y.gtimg.cn" in lower || "y.qq.com" in lower -> {
      TX_SIZE_REGEX.replace(raw) { m ->
        val cur = m.groupValues[2].toIntOrNull() ?: 0
        if (cur < targetPx) "${m.groupValues[1]}800x800${m.groupValues[4]}" else m.value
      }
    }
    "kugou.com" in lower || "kugoucdn.com" in lower -> {
      KG_SIZE_REGEX.replace(raw, "/480/")
    }
    "kuwo.cn" in lower -> {
      KW_SIZE_REGEX.replace(raw, "$1500$2")
    }
    else -> raw
  }
}
