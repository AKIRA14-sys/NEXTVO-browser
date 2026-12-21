package com.nextvo.browser

import android.content.Intent
import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.room.Room
import com.nextvo.browser.data.*
import com.nextvo.browser.extraction.ProductExtractor
import com.nextvo.browser.extraction.PublicImageProbe
import com.nextvo.browser.extraction.EXTRACT_JS
import com.nextvo.browser.browser.NavigationDecision
import com.nextvo.browser.browser.NavigationPolicy
import com.nextvo.browser.admin.HandoffDraftBuilder
import com.nextvo.browser.admin.AndroidShareContract
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private val Ink = Color(0xFF080B12); private val Panel = Color(0xFF121925); private val Mint = Color(0xFF52F2C2); private val Muted = Color(0xFF9AA8B8)
private class BrowserTabState(val id:Int, initialUrl:String){var url by mutableStateOf(initialUrl);var view by mutableStateOf<WebView?>(null)}
class MainActivity : ComponentActivity() {
    private lateinit var db: BrowserDatabase
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
        db = Room.databaseBuilder(applicationContext, BrowserDatabase::class.java, "nextvo-browser.db").addMigrations(BrowserDatabase.MIGRATION_1_2, BrowserDatabase.MIGRATION_2_3, BrowserDatabase.MIGRATION_3_4).build()
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary=Mint, background=Ink, surface=Panel, onPrimary=Ink, onBackground=Color.White, onSurface=Color.White)) { App(db) } }
    }
    override fun onDestroy(){if(::db.isInitialized)db.close();super.onDestroy()}
}

private fun safeIntentWebFallback(raw: String): String? = runCatching {
    val intent = Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
    if (intent.scheme != "https") return@runCatching null
    NavigationPolicy.safeHttpsFallback(intent.getStringExtra("browser_fallback_url"))
}.getOrNull()

@Composable private fun App(db: BrowserDatabase) {
    var section by remember { mutableStateOf("Home") }; var url by remember { mutableStateOf("https://www.google.com") }; var address by remember { mutableStateOf("") }; var extractorUrl by remember { mutableStateOf("") }
    val tabs=remember{mutableStateListOf(BrowserTabState(1,"https://www.google.com"))};var selectedTabId by remember{mutableIntStateOf(1)};var nextTabId by remember{mutableIntStateOf(2)};var tabPicker by remember{mutableStateOf(false)}
    var web by remember { mutableStateOf<WebView?>(null) }; var webGeneration by remember { mutableIntStateOf(0) }; var product by remember { mutableStateOf<ProductEntity?>(null) }; var pendingAppLink by remember { mutableStateOf<NavigationDecision.AppLink?>(null) }; var navError by remember { mutableStateOf("") }
    val activeTab=tabs.firstOrNull{it.id==selectedTabId} ?: tabs.first()
    var products by remember { mutableStateOf(emptyList<ProductEntity>()) }; var bookmarks by remember { mutableStateOf(emptyList<BookmarkEntity>()) }; var visits by remember { mutableStateOf(emptyList<VisitEntity>()) }; var message by remember { mutableStateOf("") }; var progress by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    LaunchedEffect(Unit) { db.products().observeAll().collect { products = it } }
    LaunchedEffect(Unit) { db.bookmarks().observeAll().collect { bookmarks = it } }
    LaunchedEffect(Unit) { db.visits().recent().collect { visits = it } }
    val lifecycleOwner=LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer=LifecycleEventObserver{_,event->when(event){Lifecycle.Event.ON_PAUSE->{tabs.forEach{it.view?.onPause()};web?.pauseTimers()};Lifecycle.Event.ON_RESUME->{tabs.forEach{it.view?.onResume()};web?.resumeTimers()};else->Unit}}
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer);tabs.toList().forEach { tab -> tab.view?.let { v -> runCatching { v.stopLoading();(v.parent as? android.view.ViewGroup)?.removeView(v);v.destroy() } };tab.view=null } }
    }
    fun interceptNonWebUrl(raw: String, target: WebView? = web) {
        when (val decision = NavigationPolicy.classify(raw)) {
            is NavigationDecision.Web -> Unit
            is NavigationDecision.Blocked -> { target?.stopLoading(); navError = decision.reason }
            is NavigationDecision.AppLink -> {
                target?.stopLoading()
                if (decision.scheme == "intent") {
                    val fallback = safeIntentWebFallback(raw)
                    if (fallback != null) {
                        url = fallback; activeTab.url = fallback; target?.loadUrl(fallback)
                        return
                    }
                }
                pendingAppLink = decision
                navError = ""
            }
        }
    }
    fun navigate(raw: String) {
        val input = raw.trim()
        if (input.isBlank()) return
        if (NavigationPolicy.hasExplicitScheme(input)) {
            when (val decision = NavigationPolicy.classify(input)) {
                is NavigationDecision.Web -> { url=decision.url;activeTab.url=decision.url;web?.loadUrl(decision.url) }
                is NavigationDecision.AppLink -> interceptNonWebUrl(input)
                is NavigationDecision.Blocked -> navError=decision.reason
            }
            return
        }
        val normalized = if (input.contains('.') && !input.contains(' ')) "https://$input" else "https://www.google.com/search?q=" + java.net.URLEncoder.encode(input, "UTF-8")
        when (val decision = NavigationPolicy.classify(normalized)) {
            is NavigationDecision.Web -> { url=decision.url;activeTab.url=decision.url;web?.loadUrl(decision.url) }
            is NavigationDecision.AppLink -> interceptNonWebUrl(normalized)
            is NavigationDecision.Blocked -> navError=decision.reason
        }
    }
    fun openMarketplaceApp() {
        val appLink = pendingAppLink ?: return
        val packageName = when (appLink.scheme) {
            "aliexpress" -> "com.alibaba.aliexpresshd"
            "temu" -> "com.einnovation.temu"
            "alibaba" -> "com.alibaba.android"
            "1688" -> "com.alibaba.wireless"
            "jumia" -> "com.jumia.android"
            "konga" -> "com.konga.android"
            "jiji" -> "jiji.ng"
            else -> null
        }
        if (packageName == null) { navError="No known marketplace app handler is configured. Stay in NEXTVO Browser and use the supplier's HTTPS product URL.";pendingAppLink=null;return }
        val launch = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(appLink.rawUrl)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(packageName)
        runCatching { context.startActivity(launch) }.onSuccess { pendingAppLink=null }.onFailure {
            pendingAppLink=null
            navError="${appLink.marketplace ?: "Marketplace"} app is not installed or cannot open this link. You are still on the last web page; paste the original HTTPS product URL to continue."
        }
    }
    Scaffold(containerColor=Ink, bottomBar={ NavigationBar(containerColor=Panel) { listOf("Home","Browser","Library","Analytics","AI & Settings").forEach { item -> NavigationBarItem(selected=section==item,onClick={section=item},icon={ Icon(when(item){"Home"->Icons.Default.Home;"Browser"->Icons.Default.Public;"Extractor"->Icons.Default.Search;"Library"->Icons.Default.Inventory2;"Analytics"->Icons.Default.Analytics;else->Icons.Default.Settings},null) },label={Text(item, fontSize=10.sp)}) } } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Ink)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp, vertical=14.dp), verticalAlignment=Alignment.CenterVertically) { Text("NEXTVO", color=Mint, fontSize=18.sp, fontWeight=FontWeight.Black); Spacer(Modifier.width(8.dp)); Text("PRODUCT BROWSER", color=Muted, fontSize=11.sp, letterSpacing=1.2.sp); Spacer(Modifier.weight(1f)); Text("●", color=Mint) }
            when(section) {
                "Browser" -> {
                    Row(Modifier.padding(horizontal=14.dp).fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).padding(10.dp), verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick={web?.goBack()}){Icon(Icons.Default.ArrowBack,null,tint=Color.White)}
                        BasicTextField(value=address.ifBlank{url},onValueChange={address=it},singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=13.sp),modifier=Modifier.weight(1f),decorationBox={inner-> Box { if(address.isEmpty()) Text(url, color=Muted,fontSize=13.sp,maxLines=1); inner() } }, keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Go), keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={navigate(address);address=""}))
                        IconButton(onClick={ navigate(address.ifBlank{url});address="" }){Icon(Icons.Default.ArrowForward,null,tint=Mint)}
                    }
                    LinearProgressIndicator(progress={progress/100f}, modifier=Modifier.fillMaxWidth().height(2.dp), color=Mint, trackColor=Ink)
                    if (pendingAppLink != null || navError.isNotBlank()) Row(Modifier.fillMaxWidth().padding(horizontal=14.dp, vertical=5.dp).background(Panel, RoundedCornerShape(12.dp)).padding(8.dp), verticalAlignment=Alignment.CenterVertically) {
                        Text(navError.ifBlank { "${pendingAppLink?.marketplace ?: "External"} app link intercepted. Your current page was kept." }, Modifier.weight(1f), color=Muted, fontSize=11.sp)
                        pendingAppLink?.let { TextButton(onClick={openMarketplaceApp()}) { Text("OPEN APP",color=Mint) } }
                        TextButton(onClick={pendingAppLink=null;navError=""}) { Text("DISMISS",color=Muted) }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp, vertical=6.dp), verticalAlignment=Alignment.CenterVertically) { TextButton(onClick={tabPicker=true}){Text("TAB ${tabs.indexOf(activeTab)+1}/${tabs.size}",color=Muted,fontSize=12.sp)}; Spacer(Modifier.weight(1f)); TextButton(onClick={val t=BrowserTabState(nextTabId++,"https://www.google.com");tabs.add(t);selectedTabId=t.id;url=t.url;web=null;webGeneration++}){Text("+ TAB",color=Mint)}; TextButton(onClick={web?.reload()}){Text("RELOAD",color=Mint)}; TextButton(onClick={lifecycleScopeSafe(context){db.bookmarks().insert(BookmarkEntity(java.util.UUID.randomUUID().toString(),web?.title.orEmpty().ifBlank{url},url));message="Bookmark saved on this device."}}){Text("BOOKMARK",color=Mint)}; Button(onClick={val active=web;if(active==null)message="Browser page is not ready. Retry after it finishes loading." else active.evaluateJavascript(EXTRACT_JS){ raw -> val data=ProductExtractor.decodeEvaluationResult(raw);val extracted=data?.let{ProductExtractor.extract(url,active.title.orEmpty(),it)};if(extracted==null)message="Could not identify product information on this page. Browse to a product detail page and retry." else {product=ProductExtractor.toEntity(url,extracted);message=""} }}, colors=ButtonDefaults.buttonColors(containerColor=Mint), contentPadding=PaddingValues(horizontal=12.dp)){Text("Extract",color=Ink)} }
                    key(activeTab.id,webGeneration) {
                        AndroidView(factory={ c-> activeTab.view ?: WebView(c).apply {
                            settings.javaScriptEnabled=true; settings.domStorageEnabled=true; settings.javaScriptCanOpenWindowsAutomatically=false
                            settings.allowFileAccess=false; settings.allowContentAccess=false; settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webViewClient=object:WebViewClient(){
                                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                                    val decision = NavigationPolicy.classify(request.url.toString())
                                    return when (decision) {
                                        is NavigationDecision.Web -> false
                                        else -> { interceptNonWebUrl(request.url.toString(), v); true }
                                    }
                                }
                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(v: WebView, url: String): Boolean {
                                    val decision = NavigationPolicy.classify(url)
                                    return when (decision) {
                                        is NavigationDecision.Web -> false
                                        else -> { interceptNonWebUrl(url, v); true }
                                    }
                                }
                                override fun onPageStarted(v:WebView,u:String?,f:android.graphics.Bitmap?){u?.let{url=it;activeTab.url=it};progress=5}
                                override fun onPageFinished(v:WebView,u:String?){progress=100;u?.let{page->lifecycleScopeSafe(context){db.visits().add(VisitEntity(title=v.title.orEmpty(),url=page))}}}
                                override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame)message="Page could not load: ${e.description}"}
                                override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean { runCatching{v.stopLoading();v.destroy()};if(web===v)web=null;activeTab.view=null;webGeneration++;progress=0;message=if(detail.didCrash())"The page renderer crashed. A fresh browser tab is being started." else "The page renderer was reclaimed by Android. The browser is restarting.";return true }
                            }
                            webChromeClient=object:WebChromeClient(){override fun onProgressChanged(v:WebView,p:Int){progress=p}}
                            loadUrl(activeTab.url);activeTab.view=this;web=this
                        }},update={it.onResume();it.resumeTimers();activeTab.view=it;web=it},modifier=Modifier.weight(1f),onRelease={v->runCatching{v.onPause();v.pauseTimers()};if(web===v)web=null})
                    }
                    Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal=8.dp), horizontalArrangement=Arrangement.SpaceEvenly){ TextButton(onClick={web?.goBack()}){Text("Back",color=Muted)};TextButton(onClick={web?.goForward()}){Text("Forward",color=Muted)};TextButton(onClick={ context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url),"Share page")) }){Text("Share",color=Muted)} }
                }
                "Home" -> LazyColumn(Modifier.fillMaxSize().padding(horizontal=20.dp)) {
                    item { Spacer(Modifier.height(14.dp)); Text("Source smarter.",fontSize=30.sp,fontWeight=FontWeight.Bold); Text("Your product sourcing workstation",color=Muted,fontSize=14.sp); Spacer(Modifier.height(10.dp)); Button(onClick={section="Extractor"},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Mint)){Text("OPEN PRODUCT LINK EXTRACTOR",color=Ink)}; Spacer(Modifier.height(12.dp)); Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(18.dp)).padding(14.dp),verticalAlignment=Alignment.CenterVertically){Text("⌕",color=Mint,fontSize=22.sp); BasicTextField(address,{address=it},Modifier.weight(1f).padding(horizontal=10.dp),textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=14.sp),decorationBox={inner->Box{if(address.isEmpty())Text("Search or enter a product URL",color=Muted);inner()}});IconButton(onClick={navigate(address);address=""}){Icon(Icons.Default.ArrowForward,null,tint=Mint)} }; Spacer(Modifier.height(24.dp));Text("SUPPLIER SHORTCUTS",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp);Spacer(Modifier.height(10.dp)) }
                    item { val suppliers=listOf("Jumia" to "https://www.jumia.com.ng","Konga" to "https://www.konga.com","Jiji" to "https://jiji.ng","Temu" to "https://www.temu.com","AliExpress" to "https://www.aliexpress.com","1688" to "https://www.1688.com","Alibaba" to "https://www.alibaba.com"); suppliers.chunked(2).forEach { row-> Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){row.forEach{ (name,link)->Column(Modifier.weight(1f).padding(bottom=10.dp).background(Panel,RoundedCornerShape(14.dp)).clickable{section="Browser";navigate(link)}.padding(15.dp)){Text(name,color=Color.White,fontWeight=FontWeight.SemiBold);Text("Open supplier ↗",color=Mint,fontSize=11.sp)} };if(row.size==1)Spacer(Modifier.weight(1f))} } }
                    item { Spacer(Modifier.height(8.dp)); Text("BOOKMARKS",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold); Spacer(Modifier.height(8.dp)) }
                    if(bookmarks.isEmpty()) item { Text("Save a page from the browser to bookmark it.",color=Muted,fontSize=12.sp) } else items(bookmarks.take(4)) { mark -> Text(mark.title.ifBlank{mark.url},color=Color.White,modifier=Modifier.fillMaxWidth().padding(vertical=5.dp).background(Panel,RoundedCornerShape(10.dp)).clickable{section="Browser";navigate(mark.url)}.padding(12.dp),maxLines=1) }
                    item { Spacer(Modifier.height(12.dp)); Text("RECENT BROWSING",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold); Spacer(Modifier.height(6.dp)) }
                    if(visits.isEmpty()) item { Text("Your visited pages will appear here.",color=Muted,fontSize=12.sp) } else items(visits.distinctBy{it.url}.take(4)) { visit -> Text(visit.title.ifBlank{visit.url},color=Color.White,modifier=Modifier.fillMaxWidth().padding(vertical=4.dp).background(Panel,RoundedCornerShape(10.dp)).clickable{section="Browser";navigate(visit.url)}.padding(12.dp),maxLines=1) }
                    item { Spacer(Modifier.height(8.dp)); Text("YOUR WORKSPACE",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold); Spacer(Modifier.height(10.dp)); Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Metric("Saved products",products.size.toString());Metric("Open tabs",tabs.size.toString())}; Spacer(Modifier.height(18.dp));Text("RECENTLY SAVED",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold) }
                    if(products.isEmpty()) item { EmptyCard("Your sourcing library is ready", "Extract a product from any accessible page and save it here.") } else items(products.take(5)){ProductRow(it){product=it}}
                }
                "Extractor" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text("NEXTVO Product Link Extractor",fontSize=24.sp,fontWeight=FontWeight.Bold)
                    Text("Paste a public supplier product URL, open it in the normal browser, then extract only information visible in your current session.",color=Muted,fontSize=13.sp)
                    TextField(extractorUrl,{extractorUrl=it},Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("Paste supplier product URL")},colors=TextFieldDefaults.colors(focusedContainerColor=Panel,unfocusedContainerColor=Panel,focusedTextColor=Color.White,unfocusedTextColor=Color.White))
                    Button(onClick={val entered=extractorUrl.trim();val raw=if(entered.isNotBlank()&&!NavigationPolicy.hasExplicitScheme(entered))"https://$entered" else entered;when(val d=NavigationPolicy.classify(raw)){is NavigationDecision.Web->{section="Browser";navigate(d.url)};is NavigationDecision.AppLink->{pendingAppLink=d;section="Browser"};is NavigationDecision.Blocked->message=d.reason}},Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Mint)){Text("OPEN IN BROWSER",color=Ink)}
                    Button(onClick={if(web==null)message="Open the supplier product page in Browser first." else {section="Browser";web?.evaluateJavascript(EXTRACT_JS){ raw -> val data=ProductExtractor.decodeEvaluationResult(raw);val extracted=data?.let{ProductExtractor.extract(url,web?.title.orEmpty(),it)};if(extracted==null)message="No product data could be verified from this page. Check the URL and current page, then retry." else product=ProductExtractor.toEntity(url,extracted) } }},Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Panel)){Text("EXTRACT CURRENT PAGE",color=Mint)}
                    Text("SHORTCUTS",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold)
                    val suppliers=listOf("Jumia" to "https://www.jumia.com.ng","Konga" to "https://www.konga.com","Temu" to "https://www.temu.com","1688" to "https://www.1688.com","AliExpress" to "https://www.aliexpress.com","Alibaba" to "https://www.alibaba.com","Jiji" to "https://jiji.ng")
                    suppliers.chunked(2).forEach{ row->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){row.forEach{(name,link)->TextButton(onClick={extractorUrl=link;section="Browser";navigate(link)},modifier=Modifier.weight(1f)){Text(name,color=Mint)}};if(row.size==1)Spacer(Modifier.weight(1f))} }
                    Text("For manual supplier URLs, paste the exact public HTTPS address. App-only links are not converted into invented web product URLs. Review extracted values before saving or sharing.",color=Muted,fontSize=12.sp)
                }
                "Library" -> { Column(Modifier.padding(20.dp)){Text("Sourcing library",fontSize=26.sp,fontWeight=FontWeight.Bold);Text("${products.size} locally saved products · available offline",color=Muted);Spacer(Modifier.height(16.dp));if(products.isEmpty())EmptyCard("Nothing saved yet","Your products will appear here after you review and save an extraction.") else LazyColumn {items(products){ProductRow(it){product=it}}} } }
                "Analytics" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)){Text("Research analytics",fontSize=26.sp,fontWeight=FontWeight.Bold);Text("Counts from this device's saved library only",color=Muted,fontSize=13.sp);Spacer(Modifier.height(18.dp));Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Metric("Saved",products.size.toString());Metric("With images",products.count{it.imageUrl.isNotBlank()}.toString())};Spacer(Modifier.height(10.dp));Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Metric("Suppliers",products.map{it.supplier}.filter{it.isNotBlank()}.distinct().size.toString());Metric("Known prices",products.count{it.price.isNotBlank()}.toString())};Spacer(Modifier.height(18.dp));if(products.isEmpty())EmptyCard("No activity yet","Analytics will reflect actual products saved on this device; no sample metrics are shown.") else {Text("SUPPLIER MIX",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold);products.groupingBy{it.supplier.ifBlank{"Unknown supplier"}}.eachCount().toList().sortedByDescending{it.second}.forEach{(supplier,total)->Row(Modifier.fillMaxWidth().padding(vertical=4.dp).background(Panel,RoundedCornerShape(10.dp)).padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween){Text(supplier,color=Color.White);Text(total.toString(),color=Mint)}}} }
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)){Text("AI & Settings",fontSize=26.sp,fontWeight=FontWeight.Bold);Text("Provider credentials are not configured",color=Muted);Spacer(Modifier.height(18.dp));EmptyCard("AI provider setup","This build keeps provider keys out of source code. Configure a secure proxy before enabling cloud AI requests.");Spacer(Modifier.height(14.dp));EmptyCard("Admin transfer","Android Sharesheet supports product-draft handoff. Direct Send requires a confirmed authenticated Admin receiving API; no endpoint is assumed.");Spacer(Modifier.height(14.dp));Text("Browser uses Android WebView. Site access controls are respected; extraction uses only page data available to your current browsing session.",color=Muted,fontSize=13.sp) }
            }
        }
    }
    if (tabPicker) {
        AlertDialog(
            onDismissRequest = { tabPicker = false },
            containerColor = Panel,
            title = { Text("Browser tabs") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    tabs.toList().forEach { tab ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                selectedTabId = tab.id
                                url = tab.url
                                web = tab.view
                                webGeneration++
                                tabPicker = false
                            }) {
                                Text(tab.url, color = if (tab.id == selectedTabId) Mint else Color.White, maxLines = 1)
                            }
                            TextButton(onClick = {
                                tab.view?.let { view ->
                                    runCatching {
                                        view.stopLoading()
                                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                                        view.destroy()
                                    }
                                    tab.view = null
                                }
                                tabs.remove(tab)
                                if (tabs.isEmpty()) tabs.add(BrowserTabState(nextTabId++, "https://www.google.com"))
                                if (selectedTabId == tab.id) {
                                    val replacement = tabs.first()
                                    selectedTabId = replacement.id
                                    url = replacement.url
                                    web = replacement.view
                                    webGeneration++
                                }
                            }) { Text("×", color = Muted) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { tabPicker = false }) { Text("DONE", color = Mint) } }
        )
    }
    if(message.isNotBlank()) AlertDialog(onDismissRequest={message=""},confirmButton={TextButton(onClick={message=""}){Text("OK",color=Mint)}},title={Text("Notice")},text={Text(message)})
    product?.let { current ->
        ProductReview(
            initial = current,
            onDismiss = { product = null },
            onSave = { edited ->
                lifecycleScopeSafe(context) {
                    db.products().save(edited)
                    message = "Saved offline in your sourcing library."
                    product = null
                }
            },
            onShare = { edited ->
                val handoff = HandoffDraftBuilder.build(edited)
                val payload = AndroidShareContract.fromValidatedDraft(handoff, edited.name)
                if (payload == null) {
                    message = handoff.error ?: "Product draft validation failed."
                } else {
                    runCatching {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType(payload.mimeType)
                            .putExtra(Intent.EXTRA_TEXT, payload.text)
                            .putExtra(Intent.EXTRA_SUBJECT, payload.subject)
                        context.startActivity(Intent.createChooser(send, "Share product draft"))
                    }.onSuccess {
                        message = "Android sharing opened. Import is not confirmed until NEXTVO Admin validates the draft." +
                            handoff.warnings.joinToString(prefix = if (handoff.warnings.isEmpty()) "" else " Note: ", separator = " ")
                    }.onFailure { error ->
                        message = "Could not open Android sharing: ${error.message ?: "no compatible share app"}"
                    }
                }
            },
            onQuote = { edited, destination, amount, quoteCurrency, stage ->
                lifecycleScopeSafe(context) {
                    db.products().save(edited)
                    db.logistics().add(DeliveryQuoteEntity(UUID.randomUUID().toString(), edited.id, stage, destination, amount=amount, currency=quoteCurrency, source="Manual user entry", verified=false))
                    message = "Delivery quotation saved for $destination. Verify it with the supplier."
                }
            }
        )
    }
}

@Composable
private fun ProductReview(
    initial: ProductEntity,
    onDismiss: () -> Unit,
    onSave: (ProductEntity) -> Unit,
    onShare: (ProductEntity) -> Unit,
    onQuote: (ProductEntity, String, Double?, String, String) -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var description by remember(initial.id) { mutableStateOf(initial.description) }
    var price by remember(initial.id) { mutableStateOf(initial.price) }
    var originalPrice by remember(initial.id) { mutableStateOf(initial.originalPrice) }
    var currency by remember(initial.id) { mutableStateOf(initial.currency) }
    var brand by remember(initial.id) { mutableStateOf(initial.brand) }
    var category by remember(initial.id) { mutableStateOf(initial.category) }
    var sku by remember(initial.id) { mutableStateOf(initial.sku) }
    var availability by remember(initial.id) { mutableStateOf(initial.availability) }
    var seller by remember(initial.id) { mutableStateOf(initial.seller) }
    val editedProduct = initial.copy(name=name, description=description, price=price, originalPrice=originalPrice, currency=currency, brand=brand, category=category, sku=sku, availability=availability, seller=seller)
    var quoteOpen by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("") }
    var feeCurrency by remember { mutableStateOf("NGN") }
    var stage by remember { mutableStateOf("Supplier to NEXTVO") }
    val reviewContext = LocalContext.current
    val galleryUrls = remember(initial.id) { (listOf(initial.imageUrl) + runCatching { org.json.JSONArray(initial.galleryImagesJson) }.getOrNull()?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()).filter(String::isNotBlank).distinct().take(16) }
    val imageChecks = remember(initial.id) { mutableStateMapOf<String, Boolean>() }
    val imageChecksPending = galleryUrls.any { it !in imageChecks }
    val checkedProduct = editedProduct.copy(
        imageUrl = galleryUrls.firstOrNull { imageChecks[it] == true }.orEmpty(),
        galleryImagesJson = org.json.JSONArray(galleryUrls.filter { imageChecks[it] == true }).toString()
    )
    val missing = buildList {
        if (initial.price.isBlank()) add("price")
        if (initial.imageUrl.isBlank()) add("main image")
        if (initial.description.isBlank()) add("description")
        if (initial.brand.isBlank()) add("brand")
        if (initial.sku.isBlank()) add("SKU")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text("Review extraction", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${initial.confidence}% confidence · ${initial.extractionMethod}", color = Mint, fontSize = 12.sp)
                Text("SOURCE · ${initial.sourceUrl}", color = Muted, fontSize = 10.sp)
                if (missing.isNotEmpty()) Text("Not found on this page: ${missing.joinToString()}. Add verified values manually.", color = Color(0xFFFFC56B), fontSize = 12.sp)
                EditField("Product name", name) { name = it }
                EditField("Description", description) { description = it }
                EditField("Brand", brand) { brand = it }
                EditField("Category", category) { category = it }
                EditField("SKU", sku) { sku = it }
                EditField("Availability", availability) { availability = it }
                EditField("Seller", seller) { seller = it }
                if(initial.rating.isNotBlank()||initial.reviewCount.isNotBlank())Text("Supplier rating: ${initial.rating.ifBlank { "unknown" }} · ${initial.reviewCount.ifBlank { "unknown" }} reviews",color=Mint,fontSize=12.sp)
                Text("Product image gallery · links are checked before save or sharing",color=Muted,fontSize=11.sp)
                galleryUrls.forEach { media -> ProductImagePreview(media) { isUsable -> imageChecks[media]=isUsable } }
                if(imageChecksPending)Text("Checking public image links… Save, copy and send become available when checks finish.",color=Muted,fontSize=11.sp)
                else if(galleryUrls.isNotEmpty()&&imageChecks.values.none{it})Text("No image link could be verified. Broken or unresolved images will be excluded from the draft.",color=Color(0xFFFFC56B),fontSize=12.sp)
                else if(imageChecks.values.any{!it})Text("${imageChecks.values.count{!it}} broken or unresolved image link(s) will be excluded from the saved product and Admin draft.",color=Color(0xFFFFC56B),fontSize=12.sp)
                (runCatching { org.json.JSONArray(initial.videosJson) }.getOrNull()?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()).take(8).forEach { media ->
                    Row(verticalAlignment=Alignment.CenterVertically){Text("Public video · $media",Modifier.weight(1f),color=Mint,fontSize=10.sp,maxLines=2);TextButton(onClick={if(NavigationPolicy.classify(media) is NavigationDecision.Web)runCatching{reviewContext.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(media)),"Open product video"))}}){Text("PLAY",color=Mint)}}
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditField("Price", price, Modifier.weight(1f)) { price = it }
                    EditField("Currency", currency, Modifier.weight(1f)) { currency = it }
                }
                EditField("Original price", originalPrice) { originalPrice=it }
                val features=runCatching{org.json.JSONArray(initial.featuresJson)}.getOrNull()
                if(features!=null&&features.length()>0){Text("FEATURES",color=Muted,fontSize=11.sp);(0 until minOf(features.length(),40)).forEach{Text("• ${features.optString(it)}",color=Color.White,fontSize=12.sp)}}
                val specs=runCatching{org.json.JSONObject(initial.specificationsJson)}.getOrNull()
                if(specs!=null&&specs.length()>0){Text("SPECIFICATIONS",color=Muted,fontSize=11.sp);specs.keys().asSequence().take(40).forEach{key->Text("$key: ${specs.optString(key)}",color=Color.White,fontSize=12.sp)}}
                val variants=runCatching{org.json.JSONArray(initial.variantsJson)}.getOrNull()
                if(variants!=null&&variants.length()>0){Text("VARIANTS",color=Muted,fontSize=11.sp);(0 until minOf(variants.length(),40)).forEach{Text(variants.optJSONObject(it)?.toString().orEmpty(),color=Color.White,fontSize=12.sp)}}
                Text("Unknown fields remain blank. Verify supplier claims before transferring.", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { quoteOpen = true }) { Text("DELIVERY", color = Mint) }
                TextButton(enabled=!imageChecksPending,onClick = { onShare(checkedProduct) }) { Text("SEND", color = Mint) }
                TextButton(enabled=!imageChecksPending,onClick = {
                    val draft = HandoffDraftBuilder.build(checkedProduct)
                    if (draft.json == null) android.widget.Toast.makeText(reviewContext, draft.error ?: "Draft invalid", android.widget.Toast.LENGTH_LONG).show()
                    else { val clipboard = reviewContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NEXTVO product draft", draft.json)); android.widget.Toast.makeText(reviewContext, "Validated JSON copied", android.widget.Toast.LENGTH_SHORT).show() }
                }) { Text("COPY JSON", color = Mint) }
                TextButton(enabled=!imageChecksPending,onClick = { onSave(checkedProduct) }) { Text("SAVE", color = Mint) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CLOSE", color = Muted) } }
    )
    if (quoteOpen) {
        AlertDialog(
            onDismissRequest = { quoteOpen = false },
            containerColor = Panel,
            title = { Text("Record a delivery quote") },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Keep each destination and delivery stage separate. Unknown fee stays blank.", color = Muted, fontSize = 12.sp)
                    EditField("Destination (city/state/country)", destination) { destination = it }
                    EditField("Fee (optional)", fee) { fee = it }
                    EditField("Currency", feeCurrency) { feeCurrency = it }
                    EditField("Stage", stage) { stage = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (destination.isNotBlank()) {
                        onQuote(checkedProduct, destination, fee.toDoubleOrNull()?.takeIf { it >= 0 }, feeCurrency, stage)
                        quoteOpen = false
                    }
                }) { Text("SAVE QUOTE", color = Mint) }
            },
            dismissButton = { TextButton(onClick = { quoteOpen = false }) { Text("CANCEL", color = Muted) } }
        )
    }
}
@Composable private fun ProductImagePreview(url:String,onResult:(Boolean)->Unit){
    var result by remember(url){mutableStateOf<com.nextvo.browser.extraction.PublicImageResult?>(null)}
    val latestResult by rememberUpdatedState(onResult)
    LaunchedEffect(url){val loaded=PublicImageProbe.load(url);result=loaded;latestResult(loaded.error==null)}
    Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(10.dp)).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        val bitmap=result?.bitmap
        if(bitmap!=null) androidx.compose.foundation.Image(bitmap.asImageBitmap(),contentDescription="Product image preview",modifier=Modifier.size(76.dp),contentScale=ContentScale.Crop)
        else Box(Modifier.size(76.dp).background(Ink,RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){if(result==null)CircularProgressIndicator(color=Mint,modifier=Modifier.size(22.dp),strokeWidth=2.dp)else Text("NO PREVIEW",color=Muted,fontSize=8.sp)}
        Column(Modifier.weight(1f)){
            Text(url,color=Muted,fontSize=9.sp,maxLines=2)
            Text(when{result==null->"Checking link…";result?.error==null->"Verified image · preview loaded";else->result?.error.orEmpty()},color=if(result?.error==null&&result!=null)Mint else Color(0xFFFFC56B),fontSize=10.sp,maxLines=2)
        }
    }
}
@Composable private fun EditField(label:String,value:String,modifier:Modifier=Modifier,onChange:(String)->Unit){Column(modifier){Text(label,color=Muted,fontSize=11.sp);TextField(value,onChange,modifier=Modifier.fillMaxWidth(),singleLine=true,colors=TextFieldDefaults.colors(focusedContainerColor=Ink,unfocusedContainerColor=Ink,focusedTextColor=Color.White,unfocusedTextColor=Color.White,focusedIndicatorColor=Mint,unfocusedIndicatorColor=Muted))}}
@Composable private fun androidx.compose.foundation.layout.RowScope.Metric(label:String,value:String){Column(Modifier.weight(1f).background(Panel,RoundedCornerShape(14.dp)).padding(15.dp)){Text(value,color=Mint,fontSize=24.sp,fontWeight=FontWeight.Bold);Text(label,color=Muted,fontSize=12.sp)}}
@Composable private fun EmptyCard(title:String,body:String){Column(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(16.dp)).padding(18.dp)){Text(title,color=Color.White,fontWeight=FontWeight.SemiBold);Spacer(Modifier.height(6.dp));Text(body,color=Muted,fontSize=13.sp)}}
@Composable private fun ProductRow(p:ProductEntity,onClick:()->Unit){Column(Modifier.fillMaxWidth().padding(vertical=5.dp).background(Panel,RoundedCornerShape(14.dp)).clickable(onClick=onClick).padding(14.dp)){Text(p.name,color=Color.White,fontWeight=FontWeight.SemiBold);Text(p.supplier+if(p.price.isNotBlank())" · ${p.currency} ${p.price}" else " · price unknown",color=Mint,fontSize=12.sp);Text(p.sourceUrl,color=Muted,fontSize=10.sp,maxLines=1)}}
private fun lifecycleScopeSafe(context:android.content.Context,block:suspend()->Unit){(context as? ComponentActivity)?.lifecycleScope?.launch{block()}}
