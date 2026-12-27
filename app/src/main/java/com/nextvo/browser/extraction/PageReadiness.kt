package com.nextvo.browser.extraction

/**
 * Light in-page checks used only after the WebView reports load finished.
 * Does not fetch remote data and does not bypass site access controls.
 */
internal object PageReadiness {

    /** Returns true when the page likely has product title/price/image signals. */
    const val CHECK_JS: String = """(function(){
      try {
        var title = (document.querySelector('meta[property="og:title"]')||{}).content
          || (document.querySelector('h1')||{}).innerText
          || document.title || '';
        title = (title||'').trim();
        var priceMeta = (document.querySelector('meta[property="product:price:amount"],meta[property="og:price:amount"]')||{}).content || '';
        var priceNode = document.querySelector('[itemprop="price"],[class*="price" i],[data-price]');
        var hasPrice = !!(priceMeta && String(priceMeta).trim()) || !!(priceNode && (priceNode.getAttribute('content')||priceNode.textContent||'').trim());
        var img = document.querySelector('meta[property="og:image"],[itemprop="image"],[class*="gallery" i] img,[class*="product-image" i] img');
        var hasImage = !!(img && (img.content || img.currentSrc || img.src));
        var host = String(location.hostname || '').toLowerCase();
        var supplierHost = host.indexOf('aliexpress') >= 0 || host.indexOf('alibaba') >= 0;
        var supplierImage = !!document.querySelector('img[src*="alicdn"],img[data-src*="alicdn"],img[src*="alibaba"],img[data-src*="alibaba"],img[src*="aliimg"],img[data-src*="aliimg"]');
        var detailData = false;
        try { detailData = !!(window.detailData && typeof window.detailData === 'object'); } catch (eDetailData) {}
        var ld = false;
        document.querySelectorAll('script[type="application/ld+json"]').forEach(function(s){
          try {
            var t = s.textContent||'';
            if (t.indexOf('"Product"') >= 0 || t.indexOf("'Product'") >= 0) ld = true;
          } catch (e) {}
        });
        var productImage = hasImage || supplierImage;
        var ready = supplierHost
          ? !!(title && (hasPrice || supplierImage || detailData))
          : !!(title && (hasPrice || hasImage || ld));
        return JSON.stringify({
          ready: ready,
          title: title.slice(0,120),
          hasPrice: !!hasPrice,
          hasImage: !!productImage,
          hasJsonLd: !!ld
        });
      } catch (e) {
        return JSON.stringify({ ready: false, title: '', hasPrice: false, hasImage: false, hasJsonLd: false });
      }
    })()"""

    data class Snapshot(
        val ready: Boolean = false,
        val title: String = "",
        val hasPrice: Boolean = false,
        val hasImage: Boolean = false,
        val hasJsonLd: Boolean = false
    )

    fun parse(raw: String?): Snapshot {
        val decoded = ProductExtractor.decodeEvaluationResult(raw.orEmpty()) ?: raw.orEmpty()
        val root = runCatching { org.json.JSONObject(decoded) }.getOrNull() ?: return Snapshot()
        return Snapshot(
            ready = root.optBoolean("ready"),
            title = root.optString("title"),
            hasPrice = root.optBoolean("hasPrice"),
            hasImage = root.optBoolean("hasImage"),
            hasJsonLd = root.optBoolean("hasJsonLd")
        )
    }
}
