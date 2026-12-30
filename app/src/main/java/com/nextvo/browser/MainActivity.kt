package com.nextvo.browser

import android.content.Intent
import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.nextvo.browser.extraction.PageReadiness
import com.nextvo.browser.extraction.PublicImageProbe
import com.nextvo.browser.extraction.EXTRACT_JS
import com.nextvo.browser.browser.NavigationDecision
import com.nextvo.browser.browser.NavigationPolicy
import com.nextvo.browser.admin.HandoffDraftBuilder
import com.nextvo.browser.admin.AndroidShareContract
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONObject
import java.util.UUID

private val Ink = Color(0xFF080B12); private val Panel = Color(0xFF121925); private val Mint = Color(0xFF52F2C2); private val Muted = Color(0xFF9AA8B8)
private class BrowserTabState(val id:Int, initialUrl:String){
    var url by mutableStateOf(initialUrl)
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var isLoading by mutableStateOf(false)
    var pendingUrl by mutableStateOf("")
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var error by mutableStateOf("")
    var restoringAfterFailure by mutableStateOf(false)
    var view by mutableStateOf<WebView?>(null)
    var savedWebState:Bundle? = null
    var pendingAppLink by mutableStateOf<NavigationDecision.AppLink?>(null)
}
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
    val tabSaver=listSaver<SnapshotStateList<BrowserTabState>,String>(save={state->state.flatMap{listOf(it.id.toString(),it.url,it.title)}},restore={saved->mutableStateListOf<BrowserTabState>().apply{saved.chunked(3).forEach{row->if(row.size==3)add(BrowserTabState(row[0].toIntOrNull()?:1,row[1]).also{it.title=row[2]})};if(isEmpty())add(BrowserTabState(1,"https://www.google.com"))}})
    val tabs=rememberSaveable(saver=tabSaver){mutableStateListOf(BrowserTabState(1,"https://www.google.com"))};var selectedTabId by rememberSaveable{mutableIntStateOf(1)};var nextTabId by rememberSaveable{mutableIntStateOf(2)};var tabPicker by remember{mutableStateOf(false)}
    var webGeneration by remember { mutableIntStateOf(0) }; var product by remember { mutableStateOf<ProductEntity?>(null) }
    val activeTab=tabs.firstOrNull{it.id==selectedTabId} ?: tabs.first()
    BackHandler(enabled=section=="Browser"&&activeTab.canGoBack){activeTab.view?.goBack()}
    var products by remember { mutableStateOf(emptyList<ProductEntity>()) }; var bookmarks by remember { mutableStateOf(emptyList<BookmarkEntity>()) }; var visits by remember { mutableStateOf(emptyList<VisitEntity>()) }; var message by remember { mutableStateOf("") }
    var extractStatus by remember { mutableStateOf("") }
    var extractJob by remember { mutableStateOf<Job?>(null) }
    var extractRequestToken by remember { mutableLongStateOf(0L) }
    var extractRequestTabId by remember { mutableStateOf<Int?>(null) }
    var extractRequestUrl by remember { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(Unit) { db.products().observeAll().collect { products = it } }
    LaunchedEffect(Unit) { db.bookmarks().observeAll().collect { bookmarks = it } }
    LaunchedEffect(Unit) { db.visits().recent().collect { visits = it } }
    val lifecycleOwner=LocalLifecycleOwner.current
    val currentActiveTab by rememberUpdatedState(activeTab)
    DisposableEffect(lifecycleOwner) {
        val observer=LifecycleEventObserver{_,event->when(event){Lifecycle.Event.ON_PAUSE->{tabs.forEach{it.view?.onPause()};currentActiveTab.view?.pauseTimers()};Lifecycle.Event.ON_RESUME->{tabs.forEach{it.view?.onResume()};currentActiveTab.view?.resumeTimers()};else->Unit}}
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            tabs.toList().forEach { tab -> tab.view?.let { view -> runCatching { view.stopLoading();(view.parent as? android.view.ViewGroup)?.removeView(view);view.destroy() } };tab.view=null }
        }
    }
    fun cancelExtraction() {
        extractRequestToken++
        extractJob?.cancel()
        extractJob=null
        extractStatus=""
        extractRequestTabId=null
        extractRequestUrl=""
    }
    fun releaseTabView(tab: BrowserTabState, preserveState: Boolean) {
        val view=tab.view ?: return
        if (preserveState) tab.savedWebState=runCatching{Bundle().also{view.saveState(it)}}.getOrNull()
        runCatching { view.stopLoading();(view.parent as? android.view.ViewGroup)?.removeView(view);view.destroy() }
        tab.view=null
    }
    fun selectTab(tab: BrowserTabState) {
        if(tab.id==selectedTabId)return
        cancelExtraction()
        releaseTabView(activeTab,true)
        selectedTabId=tab.id
        url=tab.url
        address=""
        webGeneration++
    }
    fun openUrlInNewTab(rawUrl: String) {
        when (val decision = NavigationPolicy.classify(rawUrl)) {
            is NavigationDecision.Web -> {
                cancelExtraction()
                val previousTab=activeTab
                val newTab=BrowserTabState(nextTabId++,decision.url)
                tabs.add(newTab)
                selectTab(newTab)
                previousTab.error=""
            }
            is NavigationDecision.AppLink -> {
                activeTab.pendingAppLink=decision
                activeTab.error=""
            }
            is NavigationDecision.Blocked -> {
                activeTab.error=decision.reason
            }
        }
    }
    fun interceptNonWebUrl(raw: String, tab: BrowserTabState = activeTab, target: WebView? = tab.view) {
        when (val decision = NavigationPolicy.classify(raw)) {
            is NavigationDecision.Web -> Unit
            is NavigationDecision.Blocked -> { if(extractRequestTabId==tab.id)cancelExtraction();target?.stopLoading();tab.error=decision.reason }
            is NavigationDecision.AppLink -> {
                if(extractRequestTabId==tab.id)cancelExtraction()
                target?.stopLoading()
                if (decision.scheme == "intent") {
                    val fallback = safeIntentWebFallback(raw)
                    if (fallback != null) {
                        tab.error=""
                        tab.savedWebState=null
                        tab.pendingUrl=fallback
                        target?.loadUrl(fallback)
                        return
                    }
                }
                tab.pendingAppLink = decision
                tab.error = ""
            }
        }
    }
    fun navigate(raw: String, tab: BrowserTabState = activeTab) {
        val input = raw.trim()
        if (input.isBlank()) return
        cancelExtraction()
        val destination = if (NavigationPolicy.hasExplicitScheme(input)) input else if (input.contains('.') && !input.contains(' ')) "https://$input" else "https://www.google.com/search?q=" + java.net.URLEncoder.encode(input, "UTF-8")
        when (val decision = NavigationPolicy.classify(destination)) {
            is NavigationDecision.Web -> {
                tab.error="";tab.pendingAppLink=null;tab.savedWebState=null;tab.pendingUrl=decision.url
                tab.isLoading=true;tab.progress=5
                tab.view?.loadUrl(decision.url)
            }
            is NavigationDecision.AppLink -> interceptNonWebUrl(destination,tab)
            is NavigationDecision.Blocked -> tab.error=decision.reason
        }
    }
    fun extractCurrent(tab:BrowserTabState=activeTab) {
        val view=tab.view
        if(view==null){message="Browser page is not ready. Wait for the page to load, then retry extraction.";return}
        if(tab.isLoading){message="Wait for the current page to finish loading before extracting so the source URL and page data match.";return}

        cancelExtraction()
        extractStatus="Waiting for product information..."
        message=""
        val requestTabId=tab.id
        val requestUrl=tab.url
        val sourceTitle=tab.title.ifBlank{view.title.orEmpty()}
        val requestToken=extractRequestToken
        extractRequestTabId=requestTabId
        extractRequestUrl=requestUrl
        val scope=(context as? ComponentActivity)?.lifecycleScope
        if(scope==null){cancelExtraction();message="Could not start product extraction. Retry from the browser.";return}

        extractJob=scope.launch {
            try {
                val stepMs=450L
                val ready=withTimeoutOrNull(5500L) {
                    while(isActive) {
                        val current=tabs.firstOrNull{it.id==requestTabId}
                        if(current==null||selectedTabId!=requestTabId||current.url!=requestUrl||current.view!==view) {
                            return@withTimeoutOrNull false
                        }
                        if(current.isLoading) {
                            delay(stepMs)
                            continue
                        }
                        val snapshot=suspendCancellableCoroutine<PageReadiness.Snapshot>{cont->
                            view.evaluateJavascript(PageReadiness.CHECK_JS){raw->
                                if(cont.isActive)cont.resume(PageReadiness.parse(raw))
                            }
                        }
                        if(snapshot.ready)return@withTimeoutOrNull true
                        delay(stepMs)
                        if(extractRequestToken==requestToken)extractStatus="Waiting for product information..."
                    }
                    false
                } ?: false

                if(!isActive)return@launch
                val current=tabs.firstOrNull{it.id==requestTabId}
                if(current==null||selectedTabId!=requestTabId||current.url!=requestUrl||current.view!==view||current.isLoading)return@launch

                extractStatus=if(ready)"Extracting product..." else "Extracting with available page data..."
                val rawResult=suspendCancellableCoroutine<String?>{cont->
                    view.evaluateJavascript(EXTRACT_JS){raw->
                        if(cont.isActive)cont.resume(raw)
                    }
                }
                if(!isActive)return@launch
                val stillSame=tabs.any{it.id==requestTabId&&it.url==requestUrl&&it.view===view}&&selectedTabId==requestTabId
                if(!stillSame)return@launch

                val decoded=ProductExtractor.decodeEvaluationResult(rawResult.orEmpty())
                val extracted=decoded?.let{ProductExtractor.extract(requestUrl,sourceTitle,it)}
                if(extracted==null){
                    message="No product could be verified on this page. Check that this is a product detail page and that its information is visible in your current session."
                    product=null
                } else {
                    product=ProductExtractor.toEntity(requestUrl,extracted)
                    message=""
                }
            } finally {
                if(extractRequestToken==requestToken){
                    extractStatus=""
                    extractJob=null
                    extractRequestTabId=null
                    extractRequestUrl=""
                }
            }
        }
    }
    fun openMarketplaceApp() {
        val appLink = activeTab.pendingAppLink ?: return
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
        if (packageName == null) { activeTab.error="No known marketplace app handler is configured. Stay in NEXTVO Browser and use the supplier's HTTPS product URL.";activeTab.pendingAppLink=null;return }
        val launch = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(appLink.rawUrl)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(packageName)
        runCatching { context.startActivity(launch) }.onSuccess { activeTab.pendingAppLink=null }.onFailure {
            activeTab.pendingAppLink=null
            activeTab.error="${appLink.marketplace ?: "Marketplace"} app is not installed or cannot open this link. You are still on the last web page; paste the original HTTPS product URL to continue."
        }
    }
    Scaffold(containerColor=Ink, bottomBar={ NavigationBar(containerColor=Panel) { listOf("Home","Browser","Library","Analytics","AI & Settings").forEach { item -> NavigationBarItem(selected=section==item,onClick={section=item},icon={ Icon(when(item){"Home"->Icons.Default.Home;"Browser"->Icons.Default.Public;"Extractor"->Icons.Default.Search;"Library"->Icons.Default.Inventory2;"Analytics"->Icons.Default.Analytics;else->Icons.Default.Settings},null) },label={Text(item, fontSize=10.sp)}) } } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Ink)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp, vertical=14.dp), verticalAlignment=Alignment.CenterVertically) { Text("NEXTVO", color=Mint, fontSize=18.sp, fontWeight=FontWeight.Black); Spacer(Modifier.width(8.dp)); Text("PRODUCT BROWSER", color=Muted, fontSize=11.sp, letterSpacing=1.2.sp); Spacer(Modifier.weight(1f)); Text("●", color=Mint) }
            when(section) {
                "Browser" -> {
                    Row(Modifier.padding(horizontal=14.dp).fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).padding(10.dp), verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick={activeTab.view?.goBack()}){Icon(Icons.Default.ArrowBack,null,tint=Color.White)}
                        BasicTextField(value=address.ifBlank{activeTab.pendingUrl.ifBlank{activeTab.url}},onValueChange={address=it},singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=13.sp),modifier=Modifier.weight(1f),decorationBox={inner-> Box { if(address.isEmpty()) Text(url, color=Muted,fontSize=13.sp,maxLines=1); inner() } }, keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Go), keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={navigate(address);address=""}))
                        IconButton(onClick={ navigate(address.ifBlank{url});address="" }){Icon(Icons.Default.ArrowForward,null,tint=Mint)}
                    }
                    LinearProgressIndicator(progress={activeTab.progress/100f},  modifier=Modifier.fillMaxWidth().height(2.dp), color=Mint, trackColor=Ink)
                    if(extractStatus.isNotBlank()) Text(extractStatus,color=Muted,fontSize=12.sp,modifier=Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=4.dp))
                    if (activeTab.pendingAppLink != null || activeTab.error.isNotBlank()) Row(Modifier.fillMaxWidth().padding(horizontal=14.dp, vertical=5.dp).background(Panel, RoundedCornerShape(12.dp)).padding(8.dp), verticalAlignment=Alignment.CenterVertically) {
                        Text(activeTab.error.ifBlank { "${activeTab.pendingAppLink?.marketplace ?: "External"} app link intercepted. Your current page was kept." }, Modifier.weight(1f), color=Muted, fontSize=11.sp)
                        activeTab.pendingAppLink?.let { TextButton(onClick={openMarketplaceApp()}) { Text("OPEN APP",color=Mint) } }
                        TextButton(onClick={activeTab.pendingAppLink=null;activeTab.error=""}) { Text("DISMISS",color=Muted) }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp, vertical=6.dp), verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick={tabPicker=true}){Text("TAB ${tabs.indexOf(activeTab)+1}/${tabs.size}",color=Muted,fontSize=12.sp)}
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick={val t=BrowserTabState(nextTabId++,"https://www.google.com");tabs.add(t);selectTab(t)}){Text("+ TAB",color=Mint)}
                        TextButton(onClick={activeTab.view?.reload()}){Text("RELOAD",color=Mint)}
                        TextButton(onClick={lifecycleScopeSafe(context){db.bookmarks().insert(BookmarkEntity(UUID.randomUUID().toString(),activeTab.title.ifBlank{activeTab.url},activeTab.url));message="Bookmark saved on this device."}}){Text("BOOKMARK",color=Mint)}
                    }
                    key(activeTab.id,webGeneration) {
                        AndroidView(factory={ c-> activeTab.view ?: WebView(c).apply {
                            settings.javaScriptEnabled=true
                            settings.domStorageEnabled=true
                            settings.databaseEnabled=true
                            settings.loadsImagesAutomatically=true
                            settings.javaScriptCanOpenWindowsAutomatically=true
                            settings.setSupportMultipleWindows(true)
                            settings.allowFileAccess=false
                            settings.allowContentAccess=false
                            settings.mixedContentMode=WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            fun syncTabHistory(view:WebView){activeTab.canGoBack=view.canGoBack();activeTab.canGoForward=view.canGoForward();activeTab.title=view.title.orEmpty()}
                            webViewClient=object:WebViewClient(){
                                override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest):Boolean = when(val d=NavigationPolicy.classify(request.url.toString())){
                                    is NavigationDecision.Web->false
                                    else->{interceptNonWebUrl(request.url.toString(),activeTab,v);true}
                                }
                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(v:WebView,destination:String):Boolean = when(NavigationPolicy.classify(destination)){
                                    is NavigationDecision.Web->false
                                    else->{interceptNonWebUrl(destination,activeTab,v);true}
                                }
                                override fun onPageStarted(v:WebView,u:String?,favicon:android.graphics.Bitmap?){if(extractRequestTabId==activeTab.id)cancelExtraction();activeTab.isLoading=true;activeTab.progress=5;activeTab.pendingAppLink=null;activeTab.restoringAfterFailure=false;syncTabHistory(v)}
                                override fun onPageFinished(v:WebView,u:String?){
                                    v.isFocusable=true;v.isFocusableInTouchMode=true;v.isClickable=true;v.requestFocus()
                                    activeTab.isLoading=false;activeTab.progress=100
                                    val committed=u?.let{NavigationPolicy.classify(it) as? NavigationDecision.Web}?.url
                                    if(committed!=null){activeTab.url=committed;activeTab.pendingUrl="";if(activeTab.id==selectedTabId)url=committed;lifecycleScopeSafe(context){db.visits().add(VisitEntity(title=v.title.orEmpty(),url=committed))}}
                                    syncTabHistory(v)
                                }
                                override fun onReceivedError(v:WebView,request:WebResourceRequest,error:WebResourceError){
                                    if(request.isForMainFrame){activeTab.isLoading=false;activeTab.progress=0;activeTab.error="Page could not load: ${error.description}. Kept the last valid page URL.";val committed=activeTab.url;if(committed.isNotBlank()&&committed!=request.url.toString()&&!activeTab.restoringAfterFailure){activeTab.restoringAfterFailure=true;activeTab.pendingUrl="";v.post{runCatching{v.stopLoading();v.loadUrl(committed)}}}}
                                }
                                override fun onReceivedHttpError(v:WebView,request:WebResourceRequest,errorResponse:WebResourceResponse){
                                    if(request.isForMainFrame&&errorResponse.statusCode>=400){activeTab.isLoading=false;activeTab.error="Page returned HTTP ${errorResponse.statusCode}. Kept the last valid page URL.";val committed=activeTab.url;if(committed.isNotBlank()&&committed!=request.url.toString()&&!activeTab.restoringAfterFailure){activeTab.restoringAfterFailure=true;activeTab.pendingUrl="";v.post{runCatching{v.stopLoading();v.loadUrl(committed)}}}}
                                }
                                override fun doUpdateVisitedHistory(v:WebView,u:String?,isReload:Boolean){syncTabHistory(v);u?.let{if(extractRequestTabId==activeTab.id&&it!=extractRequestUrl)cancelExtraction();if(!activeTab.isLoading&&NavigationPolicy.classify(it)is NavigationDecision.Web){activeTab.url=it;if(activeTab.id==selectedTabId)url=it}}}
                                override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean{
                                    if(extractRequestTabId==activeTab.id)cancelExtraction()
                                    runCatching{v.stopLoading();(v.parent as? android.view.ViewGroup)?.removeView(v);v.destroy()}
                                    activeTab.view=null;activeTab.savedWebState=null;activeTab.isLoading=false;activeTab.progress=0
                                    activeTab.error=if(detail.didCrash())"This page's renderer crashed. Reopening the tab at its last valid page." else "Android reclaimed this page renderer. Reopening the tab at its last valid page."
                                    if(activeTab.id==selectedTabId)webGeneration++
                                    return true
                                }
                            }
                            webChromeClient=object:WebChromeClient(){
                                override fun onProgressChanged(v:WebView,p:Int){activeTab.progress=p.coerceIn(0,100);syncTabHistory(v)}
                                override fun onCreateWindow(view:WebView,isDialog:Boolean,isUserGesture:Boolean,resultMsg:android.os.Message?):Boolean{
                                    val popupTab=activeTab
                                    val fallbackHttps=if(isUserGesture)NavigationPolicy.safeHttpsFallback(view.hitTestResult?.extra) else null
                                    val transport=resultMsg?.obj as? WebView.WebViewTransport
                                    if(transport==null){
                                        if(fallbackHttps!=null)view.post{
                                            if(popupTab.id==selectedTabId&&popupTab.view===view&&tabs.any{it.id==popupTab.id})navigate(fallbackHttps,popupTab)
                                        } else popupTab.error="Could not open the extra window safely. Stay on this tab and use the product link in the page."
                                        return false
                                    }

                                    var handled=false
                                    fun destroyTransport(transportView:WebView){
                                        runCatching{transportView.stopLoading();(transportView.parent as? android.view.ViewGroup)?.removeView(transportView);transportView.destroy()}
                                    }
                                    fun handlePopupUrl(transportView:WebView,raw:String){
                                        if(raw.isBlank()||handled)return
                                        handled=true
                                        view.post{
                                            if(popupTab.id==selectedTabId&&popupTab.view===view&&tabs.any{it.id==popupTab.id}){
                                                when(val decision=NavigationPolicy.classify(raw)){
                                                    is NavigationDecision.Web->openUrlInNewTab(decision.url)
                                                    is NavigationDecision.AppLink->{popupTab.pendingAppLink=decision;popupTab.error=""}
                                                    is NavigationDecision.Blocked->{popupTab.error=decision.reason}
                                                }
                                            }
                                            destroyTransport(transportView)
                                        }
                                    }

                                    val transportWebView=WebView(view.context).apply{
                                        settings.javaScriptEnabled=true
                                        settings.domStorageEnabled=true
                                        settings.databaseEnabled=true
                                        settings.loadsImagesAutomatically=true
                                        settings.javaScriptCanOpenWindowsAutomatically=true
                                        settings.setSupportMultipleWindows(true)
                                        settings.userAgentString=view.settings.userAgentString
                                        settings.allowFileAccess=false
                                        settings.allowContentAccess=false
                                        settings.mixedContentMode=WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        CookieManager.getInstance().setAcceptCookie(true)
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
                                        webViewClient=object:WebViewClient(){
                                            override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest):Boolean{
                                                handlePopupUrl(v,request.url?.toString().orEmpty())
                                                return true
                                            }
                                            @Suppress("DEPRECATION")
                                            override fun shouldOverrideUrlLoading(v:WebView,url:String):Boolean{
                                                handlePopupUrl(v,url)
                                                return true
                                            }
                                        }
                                    }
                                    transport.webView=transportWebView
                                    resultMsg?.sendToTarget()
                                    view.postDelayed({
                                        if(!handled){
                                            handled=true
                                            if(fallbackHttps!=null&&popupTab.id==selectedTabId&&popupTab.view===view&&tabs.any{it.id==popupTab.id})navigate(fallbackHttps,popupTab)
                                            destroyTransport(transportWebView)
                                        }
                                    },2000L)
                                    return true
                                }
                            }
                            activeTab.view=this
                            val saved=activeTab.savedWebState;activeTab.savedWebState=null
                            val restored=saved?.let{runCatching{restoreState(it)}.getOrNull()}!=null
                            if(!restored)loadUrl(activeTab.pendingUrl.ifBlank{activeTab.url})
                        }},update={it.onResume();it.resumeTimers();activeTab.view=it},modifier=Modifier.weight(1f),onRelease={v->runCatching{v.onPause();v.pauseTimers()}})
                    }
                    Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal=8.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
                        TextButton(enabled=activeTab.canGoBack,onClick={activeTab.view?.goBack()}){Text("Back",color=Muted)}
                        TextButton(enabled=activeTab.canGoForward,onClick={activeTab.view?.goForward()}){Text("Forward",color=Muted)}
                        TextButton(onClick={activeTab.view?.reload()}){Text("Refresh",color=Muted)}
                        TextButton(onClick={tabPicker=true}){Text("Tabs ${tabs.size}",color=Muted)}
                    }
                    Button(onClick={extractCurrent(activeTab)},modifier=Modifier.fillMaxWidth().padding(horizontal=12.dp, vertical=6.dp).heightIn(min=54.dp),shape=RoundedCornerShape(16.dp),colors=ButtonDefaults.buttonColors(containerColor=Mint),enabled=!activeTab.isLoading){
                        Text(if(extractStatus.isNotBlank())extractStatus else "Extract this page",color=Ink,fontSize=17.sp,fontWeight=FontWeight.Bold)
                    }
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
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(onClick={val clip=(context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.primaryClip;extractorUrl=clip?.takeIf{it.itemCount>0}?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()},modifier=Modifier.weight(1f)){Text("PASTE")}
                        Button(onClick={val entered=extractorUrl.trim();val raw=if(entered.isNotBlank()&&!NavigationPolicy.hasExplicitScheme(entered))"https://$entered" else entered;when(val d=NavigationPolicy.classify(raw)){is NavigationDecision.Web->{section="Browser";navigate(d.url)};is NavigationDecision.AppLink->{activeTab.pendingAppLink=d;section="Browser"};is NavigationDecision.Blocked->message=d.reason}},modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=Mint)){Text("OPEN IN BROWSER",color=Ink)}
                    }
                    Button(onClick={section="Browser";extractCurrent(activeTab)},Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Panel)){Text("EXTRACT PRODUCT",color=Mint)}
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
                                selectTab(tab)
                                tabPicker = false
                            }) {
                                Text(tab.url, color = if (tab.id == selectedTabId) Mint else Color.White, maxLines = 1)
                            }
                            TextButton(onClick = {
                                if(extractRequestTabId==tab.id)cancelExtraction()
                                val wasSelected=selectedTabId==tab.id
                                releaseTabView(tab,false)
                                tab.savedWebState=null
                                tabs.remove(tab)
                                if (tabs.isEmpty()) tabs.add(BrowserTabState(nextTabId++, "https://www.google.com"))
                                if (wasSelected) {
                                    val replacement=tabs.first()
                                    selectedTabId=replacement.id
                                    url=replacement.url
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
            onReviewSources = { source -> product=null;section="Browser";navigate(source) },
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
    onReviewSources: (String) -> Unit,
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
    var rating by remember(initial.id) { mutableStateOf(initial.rating) }
    var reviewCount by remember(initial.id) { mutableStateOf(initial.reviewCount) }
    var featuresText by remember(initial.id) { mutableStateOf(runCatching { org.json.JSONArray(initial.featuresJson) }.getOrNull()?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }.orEmpty()) }
    var specificationsText by remember(initial.id) { mutableStateOf(runCatching { org.json.JSONObject(initial.specificationsJson) }.getOrNull()?.let { obj -> obj.keys().asSequence().map { "$it: ${obj.optString(it)}" }.joinToString("\n") }.orEmpty()) }
    var variantsText by remember(initial.id) { mutableStateOf(runCatching { org.json.JSONArray(initial.variantsJson).toString() }.getOrDefault("[]")) }
    val editedProduct = initial.copy(name=name, description=description, price=price, originalPrice=originalPrice, currency=currency, brand=brand, category=category, sku=sku, availability=availability, seller=seller, rating=rating, reviewCount=reviewCount,
        featuresJson=org.json.JSONArray(featuresText.split(',').map(String::trim).filter(String::isNotBlank)).toString(),
        specificationsJson=org.json.JSONObject().apply { specificationsText.lineSequence().forEach { line -> val colon=line.indexOf(':');if(colon>0)put(line.substring(0,colon).trim(),line.substring(colon+1).trim()) } }.toString(),
        variantsJson=runCatching { org.json.JSONArray(variantsText).toString() }.getOrDefault(initial.variantsJson))
    var quoteOpen by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("") }
    var feeCurrency by remember { mutableStateOf("NGN") }
    var stage by remember { mutableStateOf("Supplier to NEXTVO") }
    val reviewContext = LocalContext.current
    val galleryUrls = remember(initial.id) { (listOf(initial.imageUrl) + runCatching { org.json.JSONArray(initial.galleryImagesJson) }.getOrNull()?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()).filter(String::isNotBlank).distinct().take(16) }
    val imageChecks = remember(initial.id) { mutableStateMapOf<String, Boolean>() }
    val selectedImages = remember(initial.id) { mutableStateMapOf<String, Boolean>() }
    val selectedImageCount = galleryUrls.count { selectedImages[it] != false }
    val imageChecksPending = galleryUrls.any { it !in imageChecks }
    val checkedProduct = editedProduct.copy(
        imageUrl = galleryUrls.firstOrNull { selectedImages[it] != false && imageChecks[it] == true }.orEmpty(),
        galleryImagesJson = org.json.JSONArray(galleryUrls.filter { selectedImages[it] != false && imageChecks[it] == true }).toString()
    )
    val missing = buildList {
        if (initial.price.isBlank()) add("price")
        if (initial.imageUrl.isBlank()) add("main image")
        if (initial.description.isBlank()) add("description")
        if (initial.brand.isBlank()) add("brand")
        if (initial.category.isBlank()) add("category")
        if (initial.sku.isBlank()) add("SKU")
        if (initial.currency.isBlank()) add("currency")
        if (initial.availability.isBlank()) add("availability")
        if (initial.seller.isBlank()) add("seller")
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
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    EditField("Rating", rating, Modifier.weight(1f)) { rating=it }
                    EditField("Review count", reviewCount, Modifier.weight(1f)) { reviewCount=it }
                }
                EditField("Features (comma-separated)", featuresText) { featuresText=it }
                EditField("Specifications (one Name: value per line)", specificationsText, singleLine=false) { specificationsText=it }
                EditField("Variants JSON", variantsText, singleLine=false) { variantsText=it }
                Text("Select the images to include · tap a preview to enlarge",color=Muted,fontSize=11.sp)
                Text("Use ${selectedImageCount} images",color=Mint,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                galleryUrls.forEach { media -> ProductImagePreview(media,selectedImages[media] != false,{selectedImages[media]=it}) { isUsable -> imageChecks[media]=isUsable } }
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
                TextButton(onClick = { onReviewSources(initial.sourceUrl) }) { Text("REVIEW SOURCE", color = Mint) }
                TextButton(onClick = { quoteOpen = true }) { Text("DELIVERY", color = Mint) }
                TextButton(enabled=!imageChecksPending,onClick = { onShare(checkedProduct) }) { Text("SEND TO ADMIN", color = Mint) }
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
@Composable private fun ProductImagePreview(url:String,selected:Boolean,onSelected:(Boolean)->Unit,onResult:(Boolean)->Unit){
    var result by remember(url){mutableStateOf<com.nextvo.browser.extraction.PublicImageResult?>(null)}
    var previewOpen by remember(url){mutableStateOf(false)}
    val latestResult by rememberUpdatedState(onResult)
    LaunchedEffect(url){val loaded=PublicImageProbe.load(url);result=loaded;latestResult(loaded.error==null)}
    Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(10.dp)).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        val bitmap=result?.bitmap
        if(bitmap!=null) androidx.compose.foundation.Image(bitmap.asImageBitmap(),contentDescription="Tap to enlarge product image",modifier=Modifier.size(76.dp).clickable{previewOpen=true},contentScale=ContentScale.Crop)
        else Box(Modifier.size(76.dp).background(Ink,RoundedCornerShape(8.dp)).clickable(enabled=result==null){},contentAlignment=Alignment.Center){if(result==null)CircularProgressIndicator(color=Mint,modifier=Modifier.size(22.dp),strokeWidth=2.dp)else Text("NO PREVIEW",color=Muted,fontSize=8.sp)}
        Column(Modifier.weight(1f)){
            Text(url,color=Muted,fontSize=9.sp,maxLines=2)
            Text(when{result==null->"Checking link…";result?.error==null->"Verified image · preview loaded";else->result?.error.orEmpty()},color=if(result?.error==null&&result!=null)Mint else Color(0xFFFFC56B),fontSize=10.sp,maxLines=2)
        }
        Checkbox(checked=selected,onCheckedChange=onSelected,colors=CheckboxDefaults.colors(checkedColor=Mint,checkmarkColor=Ink))
    }
    if(previewOpen&&bitmap!=null)AlertDialog(onDismissRequest={previewOpen=false},containerColor=Panel,title={Text("Product image")},text={androidx.compose.foundation.Image(bitmap.asImageBitmap(),contentDescription="Full product image",modifier=Modifier.fillMaxWidth().heightIn(max=420.dp),contentScale=ContentScale.Fit)},confirmButton={TextButton(onClick={previewOpen=false}){Text("CLOSE",color=Mint)}})
}
@Composable private fun EditField(label:String,value:String,modifier:Modifier=Modifier,singleLine:Boolean=true,onChange:(String)->Unit){Column(modifier){Text(label,color=Muted,fontSize=11.sp);TextField(value,onChange,modifier=Modifier.fillMaxWidth(),singleLine=singleLine,colors=TextFieldDefaults.colors(focusedContainerColor=Ink,unfocusedContainerColor=Ink,focusedTextColor=Color.White,unfocusedTextColor=Color.White,focusedIndicatorColor=Mint,unfocusedIndicatorColor=Muted))}}
@Composable private fun androidx.compose.foundation.layout.RowScope.Metric(label:String,value:String){Column(Modifier.weight(1f).background(Panel,RoundedCornerShape(14.dp)).padding(15.dp)){Text(value,color=Mint,fontSize=24.sp,fontWeight=FontWeight.Bold);Text(label,color=Muted,fontSize=12.sp)}}
@Composable private fun EmptyCard(title:String,body:String){Column(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(16.dp)).padding(18.dp)){Text(title,color=Color.White,fontWeight=FontWeight.SemiBold);Spacer(Modifier.height(6.dp));Text(body,color=Muted,fontSize=13.sp)}}
@Composable private fun ProductRow(p:ProductEntity,onClick:()->Unit){Column(Modifier.fillMaxWidth().padding(vertical=5.dp).background(Panel,RoundedCornerShape(14.dp)).clickable(onClick=onClick).padding(14.dp)){Text(p.name,color=Color.White,fontWeight=FontWeight.SemiBold);Text(p.supplier+if(p.price.isNotBlank())" · ${p.currency} ${p.price}" else " · price unknown",color=Mint,fontSize=12.sp);Text(p.sourceUrl,color=Muted,fontSize=10.sp,maxLines=1)}}
private fun lifecycleScopeSafe(context:android.content.Context,block:suspend()->Unit){(context as? ComponentActivity)?.lifecycleScope?.launch{block()}}
