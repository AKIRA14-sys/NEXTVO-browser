package com.nextvo.browser.extraction

/** Runs only in the foreground page that the user opened; no hidden fetches or access-control bypasses. */
internal const val EXTRACT_JS = """(function () {
  function meta() {
    var names = Array.prototype.slice.call(arguments);
    for (var i = 0; i < names.length; i++) {
      var e = document.querySelector('meta[property="' + names[i] + '"],meta[name="' + names[i] + '"]');
      if (e && e.content) return e.content.trim();
    }
    return '';
  }

  function absUrl(value) {
    try { return new URL(value, location.href).href; } catch (e) { return ''; }
  }

  function isBadImage(value) {
    if (!value || !/^https?:\/\//i.test(value)) return true;
    var s = String(value).toLowerCase();
    return s.indexOf('null') >= 0 || s.indexOf('undefined') >= 0 ||
      s.indexOf('logo') >= 0 || s.indexOf('sprite') >= 0 || s.indexOf('avatar') >= 0 ||
      s.indexOf('.svg') >= 0 || /\/(icon|favicon)/i.test(s);
  }

  function pushImg(arr, value) {
    var url = absUrl(value);
    if (!url || isBadImage(url)) return;
    if (arr.indexOf(url) < 0) arr.push(url);
  }

  function parsePriceText(text) {
    if (!text) return { price: '', currency: '' };
    var value = String(text).replace(/\s+/g, ' ').trim();
    var currency = '';
    if (/NGN|₦/i.test(value)) currency = 'NGN';
    else if (/US\s*\$|USD/i.test(value)) currency = 'USD';
    else if (/€|EUR/i.test(value)) currency = 'EUR';
    else if (/£|GBP/i.test(value)) currency = 'GBP';
    else if (/¥|CNY|RMB/i.test(value)) currency = 'CNY';
    var numbers = value.match(/\d+(?:,\d{3})*(?:\.\d+)?/g);
    if (!numbers || !numbers.length) return { price: '', currency: currency };
    return { price: String(numbers[0]).replace(/,/g, ''), currency: currency };
  }

  function textOf(element) {
    return element ? String(element.innerText || element.textContent || '').replace(/\s+/g, ' ').trim() : '';
  }

  function asArray(value) { return value == null ? [] : (Array.isArray(value) ? value : [value]); }
  function addUnique(values, value) {
    var text = String(value == null ? '' : value).trim();
    if (text && values.indexOf(text) < 0) values.push(text);
  }

  // ---------- generic base: metadata, JSON-LD, itemprop, gallery and selects ----------
  var out = {
    name: meta('og:title', 'twitter:title') || (document.querySelector('h1') ? textOf(document.querySelector('h1')) : ''),
    description: meta('og:description', 'description', 'twitter:description') || '',
    image: meta('og:image', 'twitter:image') || '',
    images: [],
    videos: [meta('product:video', 'og:video')].filter(Boolean),
    price: meta('product:price:amount', 'og:price:amount') || '',
    originalPrice: meta('product:original_price:amount', 'product:price:original_amount') || '',
    currency: meta('product:price:currency', 'og:price:currency') || '',
    brand: meta('product:brand') || '',
    sku: meta('product:retailer_item_id') || '',
    category: '', availability: '', seller: '', rating: '', reviewCount: '',
    features: [], specifications: {}, variants: [], jsonLd: false,
    productCandidate: false, method: 'Open Graph / accessible page metadata'
  };

  try {
    var ldScripts = document.querySelectorAll('script[type="application/ld+json"]');
    for (var si = 0; si < ldScripts.length; si++) {
      var raw = ldScripts[si].textContent || '';
      if (!raw) continue;
      var data;
      try { data = JSON.parse(raw); } catch (e1) { continue; }
      var nodes = Array.isArray(data) ? data : [data];
      if (data && data['@graph']) nodes = asArray(data['@graph']);
      for (var li = 0; li < nodes.length; li++) {
        var node = nodes[li];
        if (!node) continue;
        var type = Array.isArray(node['@type']) ? node['@type'].join(',') : String(node['@type'] || '');
        if (!/Product/i.test(type)) continue;
        out.jsonLd = true;
        if (!out.name && node.name) out.name = String(node.name);
        if (!out.description && node.description) out.description = String(node.description).slice(0, 4000);
        var ldImages = node.image;
        if (typeof ldImages === 'string') pushImg(out.images, ldImages);
        else if (Array.isArray(ldImages)) {
          for (var ii = 0; ii < ldImages.length; ii++) {
            var ldImage = ldImages[ii];
            pushImg(out.images, typeof ldImage === 'string' ? ldImage : (ldImage && (ldImage.url || ldImage.contentUrl)));
          }
        } else if (ldImages) pushImg(out.images, ldImages.url || ldImages.contentUrl);
        var offers = node.offers;
        if (Array.isArray(offers)) offers = offers[0];
        if (offers) {
          if (!out.price && (offers.price != null || offers.lowPrice != null)) out.price = String(offers.price != null ? offers.price : offers.lowPrice);
          if (!out.currency && offers.priceCurrency) out.currency = String(offers.priceCurrency);
          if (!out.availability && offers.availability) out.availability = String(offers.availability).split('/').pop();
        }
        if (!out.brand && node.brand) out.brand = typeof node.brand === 'string' ? node.brand : String(node.brand.name || '');
        if (!out.sku && node.sku) out.sku = String(node.sku);
        var properties = asArray(node.additionalProperty);
        for (var pi = 0; pi < properties.length; pi++) {
          if (properties[pi] && properties[pi].name && properties[pi].value != null) out.specifications[String(properties[pi].name)] = String(properties[pi].value);
        }
        var offerVariants = asArray(node.hasVariant);
        for (var vi = 0; vi < offerVariants.length; vi++) {
          var variant = offerVariants[vi];
          if (!variant) continue;
          var variantValues = [variant.color, variant.size, variant.sku].filter(Boolean).map(String);
          if (variantValues.length) out.variants.push({ name: variant.name || 'Option', values: variantValues });
        }
      }
    }
  } catch (eLd) {}

  try {
    if (!out.price) {
      var priceNode = document.querySelector('[itemprop="price"],meta[property="product:price:amount"]');
      if (priceNode) out.price = priceNode.content || priceNode.getAttribute('content') || textOf(priceNode) || '';
    }
    if (!out.currency) {
      var currencyNode = document.querySelector('[itemprop="priceCurrency"]');
      if (currencyNode) out.currency = currencyNode.content || textOf(currencyNode) || '';
    }
    if (!out.brand) {
      var brandNode = document.querySelector('[itemprop="brand"]');
      if (brandNode) out.brand = brandNode.content || textOf(brandNode) || '';
    }
    if (!out.sku) {
      var skuNode = document.querySelector('[itemprop="sku"]');
      if (skuNode) out.sku = skuNode.content || textOf(skuNode) || '';
    }
    if (!out.availability) {
      var availabilityNode = document.querySelector('[itemprop="availability"]');
      if (availabilityNode) out.availability = String(availabilityNode.content || textOf(availabilityNode) || '').split('/').pop();
    }
  } catch (eIp) {}

  try {
    var productRoot = document.querySelector('[itemtype*="Product"], [data-testid*="product" i], [class*="product-gallery" i], [class*="product-detail" i], [id*="product-gallery" i]') || document.querySelector('main') || document.body;
    var imageSelectors = '[itemprop="image"], [data-zoom-image], [data-large-image], [class*="gallery" i] img, [class*="product-image" i], [class*="image-view" i] img';
    var galleryNodes = productRoot.querySelectorAll(imageSelectors);
    for (var gi = 0; gi < galleryNodes.length; gi++) {
      var imageNode = galleryNodes[gi];
      var imageText = (imageNode.alt || '') + ' ' + (imageNode.className || '') + ' ' + (imageNode.src || '');
      if (/(logo|avatar|sprite|icon|banner|recommend|related|sponsored)/i.test(imageText)) continue;
      pushImg(out.images, imageNode.currentSrc || imageNode.src || imageNode.getAttribute('data-zoom-image') || imageNode.getAttribute('data-large-image') || imageNode.getAttribute('data-src'));
    }
  } catch (eGallery) {}

  try {
    var selects = document.querySelectorAll('select');
    for (var selIndex = 0; selIndex < selects.length; selIndex++) {
      var select = selects[selIndex];
      var groupName = (select.getAttribute('aria-label') || select.name || 'Option').trim();
      var selectValues = [];
      for (var optionIndex = 0; optionIndex < select.options.length; optionIndex++) {
        var optionText = String(select.options[optionIndex].text || '').trim();
        if (optionText && !/select/i.test(optionText)) addUnique(selectValues, optionText);
      }
      if (selectValues.length) out.variants.push({ name: groupName.slice(0, 40), values: selectValues.slice(0, 50) });
    }
  } catch (eSelect) {}

  try {
    if (!out.description) out.description = meta('description') || '';
    if (!out.features.length) {
      var featureNodes = document.querySelectorAll('[itemprop="description"] li, .features li, [class*="feature"] li');
      for (var fi = 0; fi < featureNodes.length && out.features.length < 40; fi++) addUnique(out.features, textOf(featureNodes[fi]));
    }
    var tableRows = document.querySelectorAll('table tr');
    for (var ri = 0; ri < tableRows.length; ri++) {
      var cells = tableRows[ri].querySelectorAll('th,td');
      if (cells.length >= 2) {
        var key = textOf(cells[0]);
        var value = textOf(cells[1]);
        if (key && value && key.length < 100 && !out.specifications[key]) out.specifications[key] = value;
      }
    }
  } catch (eDetails) {}

  out.image = out.image || out.images[0] || '';
  out.productCandidate = !!(out.jsonLd || meta('product:price:amount') || document.querySelector('[itemtype*="Product"],[itemprop="price"],[itemprop="sku"]') || (document.querySelector('h1') && out.images.length));

  var host = String(location.hostname || '').toLowerCase();
  var isAliExpress = host.indexOf('aliexpress') >= 0;
  var isAlibaba = host.indexOf('alibaba') >= 0 && !isAliExpress;

  // ---------- AliExpress page-visible enrichment ----------
  function extractAliExpress() {
    if (!out.name) {
      var titleNode = document.querySelector('h1[data-pl="product-title"]') || document.querySelector('h1') || document.querySelector('[class*="title"] h1');
      if (titleNode) out.name = textOf(titleNode);
    }
    if (!out.price) {
      var currentPrice = document.querySelector('.product-price-current') || document.querySelector('[class*="price--current"]') || document.querySelector('[data-pl="product-price"]') || document.querySelector('[class*="Price"]');
      var parsedPrice = parsePriceText(textOf(currentPrice));
      if (parsedPrice.price) out.price = parsedPrice.price;
      if (parsedPrice.currency && !out.currency) out.currency = parsedPrice.currency;
    }
    if (!out.originalPrice) {
      var oldPrice = document.querySelector('.product-price-original') || document.querySelector('[class*="price--original"]') || document.querySelector('del');
      var parsedOld = parsePriceText(textOf(oldPrice));
      if (parsedOld.price) out.originalPrice = parsedOld.price;
    }

    var allImages = document.querySelectorAll('img');
    for (var ai = 0; ai < allImages.length; ai++) {
      var image = allImages[ai];
      var imageUrl = image.currentSrc || image.src || image.getAttribute('data-src') || image.getAttribute('data-lazy-src') || image.getAttribute('data-zoom-image') || '';
      var absolute = absUrl(imageUrl);
      if (!absolute) continue;
      var lowerUrl = absolute.toLowerCase();
      if (lowerUrl.indexOf('alicdn.com') < 0 && lowerUrl.indexOf('aliimg.com') < 0 && lowerUrl.indexOf('aliexpress-media') < 0) continue;
      var width = image.naturalWidth || parseInt(image.getAttribute('width') || '0', 10);
      if (width && width < 80) continue;
      pushImg(out.images, absolute);
    }

    if (!out.description) {
      var descriptionNode = document.querySelector('[data-pl="product-description"]') || document.querySelector('#product-description') || document.querySelector('[class*="description"]');
      var descriptionText = textOf(descriptionNode);
      if (descriptionText.length > 20) out.description = descriptionText.slice(0, 4000);
    }
    var specRows = document.querySelectorAll('ul li, table tr');
    for (var sri = 0; sri < specRows.length; sri++) {
      var rowText = textOf(specRows[sri]);
      if (!rowText || rowText.length > 200) continue;
      var pair = rowText.split(/[:：]/);
      if (pair.length > 1) {
        var specKey = pair[0].trim();
        var specValue = pair.slice(1).join(':').trim();
        if (specKey && specValue && specKey.length < 60 && !out.specifications[specKey]) out.specifications[specKey] = specValue;
      }
    }

    var variantValues = {};
    function addAliVariant(group, value) {
      group = String(group || 'Option').trim().slice(0, 40) || 'Option';
      value = String(value || '').trim();
      if (!value || value.length > 80 || /^(select|please choose|sold out)$/i.test(value)) return;
      if (!variantValues[group]) variantValues[group] = [];
      addUnique(variantValues[group], value);
    }
    var skuNodes = document.querySelectorAll('[class*="sku-property"] li, [class*="sku-property-item"], [class*="sku-item"]');
    for (var skuIndex = 0; skuIndex < skuNodes.length; skuIndex++) {
      var skuNode = skuNodes[skuIndex];
      var groupNode = skuNode.closest('[class*="sku-property"]');
      var groupTitle = groupNode ? textOf(groupNode.querySelector('[class*="title"], [class*="name"], [class*="sku-title"]')) : '';
      groupTitle = groupTitle || skuNode.getAttribute('data-name') || 'Option';
      addAliVariant(groupTitle, skuNode.getAttribute('title') || skuNode.getAttribute('aria-label') || textOf(skuNode));
    }
    var variantGroups = [];
    for (var variantName in variantValues) {
      if (Object.prototype.hasOwnProperty.call(variantValues, variantName) && variantValues[variantName].length) {
        variantGroups.push({ name: variantName, values: variantValues[variantName].slice(0, 50) });
      }
    }
    if (variantGroups.length) out.variants = variantGroups.slice(0, 20);

    try {
      if (window.runParams && typeof window.runParams === 'object') {
        var params = window.runParams;
        var productData = (params.data && (params.data.productInfoComponent || params.data)) || params;
        if (!out.name && productData.title) out.name = String(productData.title);
      }
    } catch (eRunParams) {}
    out.method = 'AliExpress page signals';
    out.productCandidate = true;
  }

  // ---------- Alibaba page-visible enrichment ----------
  function tryAlibabaDetailData() {
    var data = null;
    try { data = window.detailData; } catch (eDetailData) { return false; }
    if (!data || typeof data !== 'object') return false;
    try {
      var product = (data.globalData && data.globalData.product) || data.product || data;
      var title = product.subject || product.title || product.productTitle;
      if (title && !out.name) out.name = String(title);

      var priceBlock = product.price || {};
      if (typeof priceBlock === 'string' || typeof priceBlock === 'number') {
        var directPrice = parsePriceText(String(priceBlock));
        if (!out.price) out.price = directPrice.price || String(priceBlock);
        if (!out.currency && directPrice.currency) out.currency = directPrice.currency;
        priceBlock = {};
      }
      var ladder = priceBlock.productLadderPrices || priceBlock.ladderPrices || [];
      if (ladder.length) {
        var low = ladder[0];
        var high = ladder[ladder.length - 1];
        var lowValue = low.price != null ? low.price : low.formatPrice;
        var highValue = high.price != null ? high.price : high.formatPrice;
        if (lowValue != null && !out.price) {
          var lowParsed = parsePriceText(String(lowValue));
          out.price = lowParsed.price || String(lowValue);
          if (!out.currency && lowParsed.currency) out.currency = lowParsed.currency;
        }
        if (highValue != null && String(highValue) !== String(lowValue) && !out.originalPrice) {
          var highParsed = parsePriceText(String(highValue));
          out.originalPrice = highParsed.price || String(highValue);
          if (!out.currency && highParsed.currency) out.currency = highParsed.currency;
        }
      } else if ((priceBlock.minPrice != null || priceBlock.maxPrice != null) && !out.price) {
        var minimum = parsePriceText(String(priceBlock.minPrice != null ? priceBlock.minPrice : priceBlock.maxPrice));
        out.price = minimum.price || String(priceBlock.minPrice != null ? priceBlock.minPrice : priceBlock.maxPrice);
        if (priceBlock.maxPrice != null && String(priceBlock.maxPrice) !== String(priceBlock.minPrice) && !out.originalPrice) {
          var maximum = parsePriceText(String(priceBlock.maxPrice));
          out.originalPrice = maximum.price || String(priceBlock.maxPrice);
          if (!out.currency && maximum.currency) out.currency = maximum.currency;
        }
        if (!out.currency && minimum.currency) out.currency = minimum.currency;
      } else if (priceBlock.formatPrice && !out.price) {
        var range = parsePriceText(String(priceBlock.formatPrice));
        out.price = range.price || String(priceBlock.formatPrice);
        if (!out.currency && range.currency) out.currency = range.currency;
      }

      var media = asArray(product.mediaItems || product.images || []);
      for (var mediaIndex = 0; mediaIndex < media.length; mediaIndex++) {
        var mediaItem = media[mediaIndex];
        var mediaUrl = '';
        if (typeof mediaItem === 'string') mediaUrl = mediaItem;
        else if (mediaItem && mediaItem.imageUrl) mediaUrl = mediaItem.imageUrl.big || mediaItem.imageUrl.normal || '';
        else if (mediaItem) mediaUrl = mediaItem.url || mediaItem.fullPathImageURI || '';
        pushImg(out.images, mediaUrl);
      }

      var attributes = asArray(product.productAttribute || product.attributes || []);
      for (var attrIndex = 0; attrIndex < attributes.length; attrIndex++) {
        var attribute = attributes[attrIndex];
        if (!attribute) continue;
        var attrName = attribute.name || attribute.attributeName;
        var attrValue = attribute.value || attribute.attributeValue;
        if (attrName && attrValue) out.specifications[String(attrName)] = String(attrValue);
      }

      var skuProperties = asArray(product.skuProps || product.skuProperties || []);
      var detailVariants = [];
      for (var propIndex = 0; propIndex < skuProperties.length; propIndex++) {
        var property = skuProperties[propIndex];
        if (!property) continue;
        var propName = property.prop || property.name || 'Option';
        var propValues = asArray(property.value || property.values || []);
        var values = [];
        for (var valueIndex = 0; valueIndex < propValues.length; valueIndex++) {
          var propValue = propValues[valueIndex];
          addUnique(values, propValue && propValue.name != null ? propValue.name : propValue);
        }
        if (values.length) detailVariants.push({ name: String(propName), values: values.slice(0, 50) });
      }
      if (detailVariants.length) out.variants = detailVariants.slice(0, 20);
      out.method = 'Alibaba detailData';
      out.productCandidate = true;
      return true;
    } catch (eDataRead) {
      return false;
    }
  }

  function extractAlibabaDom() {
    if (!out.name) {
      var titleNode = document.querySelector('h1') || document.querySelector('[class*="product-title"]') || document.querySelector('[class*="title-text"]');
      if (titleNode) out.name = textOf(titleNode);
    }
    if (!out.price) {
      var priceNode = document.querySelector('[class*="price"]') || document.querySelector('[class*="Price"]');
      var parsed = parsePriceText(textOf(priceNode));
      if (parsed.price) out.price = parsed.price;
      if (parsed.currency && !out.currency) out.currency = parsed.currency;
    }
    var images = document.querySelectorAll('img');
    for (var imageIndex = 0; imageIndex < images.length; imageIndex++) {
      var image = images[imageIndex];
      var imageUrl = image.currentSrc || image.src || image.getAttribute('data-src') || image.getAttribute('data-lazy-src') || '';
      var absolute = absUrl(imageUrl);
      if (!absolute) continue;
      var lower = absolute.toLowerCase();
      if (lower.indexOf('alicdn.com') < 0 && lower.indexOf('alibaba') < 0 && lower.indexOf('aliimg') < 0) continue;
      var width = image.naturalWidth || parseInt(image.getAttribute('width') || '0', 10);
      if (width && width < 80) continue;
      pushImg(out.images, absolute);
    }
    if (!out.description) {
      var descriptionNode = document.querySelector('#module_structure_description') || document.querySelector('[class*="description"]');
      var descriptionText = textOf(descriptionNode);
      if (descriptionText.length > 20) out.description = descriptionText.slice(0, 4000);
    }
    var specRows = document.querySelectorAll('table tr, [class*="attribute"] li, [class*="do-entry"]');
    for (var rowIndex = 0; rowIndex < specRows.length; rowIndex++) {
      var row = specRows[rowIndex];
      var cells = row.querySelectorAll('th,td');
      if (cells.length >= 2) {
        var key = textOf(cells[0]);
        var value = textOf(cells[1]);
        if (key && value && key.length < 60) out.specifications[key] = value;
      } else {
        var text = textOf(row).split(/[:：]/);
        if (text.length > 1 && text[0].trim().length < 60) out.specifications[text[0].trim()] = text.slice(1).join(':').trim();
      }
    }
    out.method = out.method.indexOf('Alibaba') >= 0 ? out.method : 'Alibaba page signals';
    out.productCandidate = true;
  }

  if (isAliExpress) {
    try { extractAliExpress(); } catch (eAliExpress) {}
  }
  if (isAlibaba) {
    try { tryAlibabaDetailData(); } catch (eAlibabaData) {}
    try { extractAlibabaDom(); } catch (eAlibabaDom) {}
  }

  // Final cleanup: retain only distinct, usable public image URLs.
  var cleanedImages = [];
  for (var imageIndex = 0; imageIndex < out.images.length; imageIndex++) pushImg(cleanedImages, out.images[imageIndex]);
  out.images = cleanedImages.slice(0, 24);
  if (out.images.length && (!out.image || isBadImage(absUrl(out.image)))) out.image = out.images[0];
  else if (out.image) out.image = absUrl(out.image);
  out.variants = out.variants.filter(function (variant) {
    return variant && variant.name && Array.isArray(variant.values) && variant.values.length;
  }).slice(0, 40);

  var path = String(location.pathname || '');
  var looksLikeProductPage = /\/item\/|\/i\/|product-detail|\/product\//i.test(path) || /\d{6,}/.test(path);
  if ((isAliExpress || isAlibaba) && !looksLikeProductPage && !out.price && out.images.length < 2) {
    out.productCandidate = false;
  } else {
    out.productCandidate = !!(out.productCandidate || out.jsonLd || out.name || out.price || out.images.length);
  }
  return JSON.stringify(out);
})()"""
