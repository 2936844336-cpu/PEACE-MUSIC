package com.peace.nativeapp.lx

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * LX 音源插件宿主 —— 用系统 WebView(V8) 执行插件，替代云端音源。
 * 不用 QuickJS：0.9.2 无 executePendingJobs，async 结果取不到；V8 完整支持 async/Promise。
 */
class LXEngine(private val context: Context, private val pluginDir: File) {

    companion object {
        private const val TAG = "LXEngine"
        private val BOOTSTRAP: String = """

window.__handlers=window.__handlers||[];window.__sources=window.__sources||[];window.__cbSeq=window.__cbSeq||0;window.__httpCbStore=window.__httpCbStore||{};
window.EVENT_NAMES={inited:'inited',request:'request',showConfigView:'showConfigView',updateAlert:'updateAlert',openDevTools:'openDevTools',log:'log'};
window.__makeLx=function(idx){
  var B64C='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  function b64e(s){var o='',i=0,t=unescape(encodeURIComponent(String(s)));while(i<t.length){var a=t.charCodeAt(i++),b=t.charCodeAt(i++),c=t.charCodeAt(i++);var e1=a>>2,e2=((a&3)<<4)|((isNaN(b)?0:b)>>4),e3=isNaN(b)?64:(((b&15)<<2)|((isNaN(c)?0:c)>>6)),e4=isNaN(c)?64:(c&63);o+=B64C.charAt(e1)+B64C.charAt(e2)+(e3===64?'=':B64C.charAt(e3))+(e4===64?'=':B64C.charAt(e4));}return o;}
  function b64d(s){var t=String(s).replace(/[^A-Za-z0-9+/=]/g,''),o='',i=0;while(i<t.length){var a=B64C.indexOf(t.charAt(i++)),b=B64C.indexOf(t.charAt(i++)),c=B64C.indexOf(t.charAt(i++)),d=B64C.indexOf(t.charAt(i++));var x=(a<<2)|(b>>4),y=((b&15)<<4)|(c>>2),z=((c&3)<<6)|d;o+=String.fromCharCode(x);if(c!==64)o+=String.fromCharCode(y);if(d!==64)o+=String.fromCharCode(z);}try{return decodeURIComponent(escape(o));}catch(e){return o;}}
  return {
    EVENT_NAMES:window.EVENT_NAMES,
    on:function(e,f){window.__handlers[idx][e]=f;},
    send:function(e,d){if(e===window.EVENT_NAMES.inited&&d&&d.sources)window.__sources[idx]=d.sources;},
    request:function(url,options,callback){if(typeof options==='function'){callback=options;options={};}var id=++window.__cbSeq;window.__httpCbStore[id]=callback;NativeBridge.httpRequest(String(url),JSON.stringify(options||{}),id);},
    utils:{
      md5:function(s){return NativeBridge.md5(String(s));},
      sha256:function(s){return NativeBridge.sha256(String(s));},
      getRandom:function(n){return Math.random().toString(36).slice(2,2+(n||8));},
      hexToString:function(h){try{var o='';for(var i=0;i<String(h).length;i+=2)o+=String.fromCharCode(parseInt(String(h).substr(i,2),16));return o;}catch(e){return h;}},
      stringToHex:function(s){var o='',x=String(s);for(var i=0;i<x.length;i++){var c=x.charCodeAt(i).toString(16);o+=c.length<2?'0'+c:c;}return o;},
      base64Encode:function(s){return b64e(String(s));},
      base64Decode:function(s){return b64d(String(s));},
      sleep:function(ms){return new Promise(function(r){setTimeout(r,ms);});},
      // 官方协议嵌套结构：utils.buffer / utils.crypto（星海等新插件依赖）
      buffer:{
        from:function(str,enc){
          enc=enc||'utf-8';
          if(typeof str==='object'&&str!==null)return str; // 已是buffer
          var s=String(str);
          if(enc==='base64')s=b64d(s);
          else if(enc==='hex'){var o='';for(var i=0;i<s.length;i+=2)o+=String.fromCharCode(parseInt(s.substr(i,2),16));s=o;}
          return {__buf:true,data:s};
        },
        bufToString:function(buf,format){
          format=format||'utf-8';
          var s=(buf&&buf.__buf)?buf.data:String(buf);
          if(format==='base64')return b64e(s);
          if(format==='hex')return (function(){var o='',x=s;for(var i=0;i<x.length;i++){var c=x.charCodeAt(i).toString(16);o+=c.length<2?'0'+c:c;}return o;})();
          return s; // utf-8
        }
      },
      crypto:{
        md5:function(s){return NativeBridge.md5(String(s));},
        sha256:function(s){return NativeBridge.sha256(String(s));},
        randomBytes:function(n){var o='';for(var i=0;i<(n||16);i++)o+=Math.floor(Math.random()*256).toString(16).padStart(2,'0');return {__buf:true,data:o,__hex:o};},
        aesEncrypt:function(buf,mode,key,iv){try{return NativeBridge.aesEncrypt(typeof buf==='string'?buf:(buf&&buf.data||''),String(key||''),String(iv||''),String(mode||'aes-128-ecb'));}catch(e){return '';}}
      }
    },
    env:'mobile',version:'2.11.0',isDev:function(){return false;},openUrl:function(){},get:function(){return undefined;},set:function(){},openConfigView:function(){},currentScriptInfo:{name:'',description:'',version:'',author:'',homepage:'',rawScript:''}
  };
};
window.__httpCb=function(id,e,r){var cb=window.__httpCbStore[id];if(typeof cb==='function'){delete window.__httpCbStore[id];var resp=r?JSON.parse(r):null;if(resp){if(resp.statusCode===undefined)resp.statusCode=resp.status;if(resp.status===undefined)resp.status=resp.statusCode;cb(e?JSON.parse(e):null,resp,resp.body);}else{cb(e?JSON.parse(e):null,null,null);}}};
window.__emitInited=function(idx){try{var h=window.__handlers[idx]['inited'];if(typeof h==='function')h({});}catch(e){}NativeBridge.result(JSON.stringify(window.__sources[idx]||{}));};
window.__callHandler=function(idx,pj){return new Promise(function(resolve){var p=JSON.parse(pj);var h=window.__handlers[idx]['request'];if(typeof h!=='function'){resolve(JSON.stringify({ok:false,error:'no handler'}));return;}Promise.resolve().then(function(){return h(p);}).then(function(r){resolve(JSON.stringify({ok:true,data:(r===undefined?null:r)}));}).catch(function(e){resolve(JSON.stringify({ok:false,error:String(e&&e.message||e)}));});}).then(function(s){NativeBridge.result(s);return s;});};
    """.trimIndent()
    }

    data class Plugin(val file: String, val name: String, val sources: List<String>, val index: Int)

    private val webView: WebView
    private val plugins = mutableListOf<Plugin>()
    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true).build()
    private var pendingResult: CompletableDeferred<String>? = null
    private val webReady = CompletableDeferred<Boolean>()
    private var cbSeq = 0
    var lastError: String? = null
        private set

    init {
        webView = WebView(context.applicationContext)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.addJavascriptInterface(JsBridge(), "NativeBridge")
        webView.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript(BOOTSTRAP) { if (!webReady.isCompleted) webReady.complete(true) }
            }
        }
        webView.loadDataWithBaseURL("https://peace.local/", "<html><body></body></html>", "text/html", "utf-8", null)
        // 兜底：3秒后如果页面还没回调，也标记就绪，避免永久等待
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!webReady.isCompleted) webReady.complete(true)
        }, 3000)
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun httpRequest(url: String, optionsJson: String, cbId: Int) {
            Thread {
                val r = doHttp(url, optionsJson)
                val errJson = (r.first ?: "").jsQuote()
                val respJson = (r.second ?: "null").jsQuote()
                postJs("__httpCb($cbId, $errJson, $respJson)")
            }.start()
        }
        @JavascriptInterface
        fun result(json: String) { pendingResult?.let { if (!it.isCompleted) it.complete(json) } }
        @JavascriptInterface
        fun log(msg: String) { Log.d(TAG, "JS:${msg.take(150)}") }
        @JavascriptInterface
        fun md5(s: String): String = hash(s, "MD5")
        @JavascriptInterface
        fun sha256(s: String): String = hash(s, "SHA-256")
        @JavascriptInterface
        fun aesEncrypt(data: String, key: String, iv: String, mode: String): String = try {
            val alg = if (mode.contains("cbc", true)) "AES/CBC/PKCS5Padding" else "AES/ECB/PKCS5Padding"
            val cipher = javax.crypto.Cipher.getInstance(alg)
            val keySpec = javax.crypto.spec.SecretKeySpec(
                if (key.toByteArray().size >= 16) key.toByteArray().copyOf(16) else key.padEnd(16, '\u0000').toByteArray().copyOf(16), "AES")
            if (mode.contains("cbc", true)) {
                val ivSpec = javax.crypto.spec.IvParameterSpec(
                    (if (iv.length >= 16) iv else iv.padEnd(16, '\u0000')).take(16).toByteArray())
                cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec, ivSpec)
            } else cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec)
            val enc = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
            enc.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) { Log.e(TAG, "aesEncrypt: ${e.message}"); "" }
        private fun hash(s: String, alg: String): String = try {
            val d = java.security.MessageDigest.getInstance(alg).digest(s.toByteArray(Charsets.UTF_8))
            d.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) { s }
    }

    private fun postJs(script: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { webView.evaluateJavascript(script, null) }
            catch (e: Exception) { Log.e(TAG, "postJs:${e.message}") }
        }
    }

    /** 同步 HTTP，返回 (err非null?, respJson) */
    private fun doHttp(url: String, optionsJson: String): Pair<String?, String?> {
        val opt = try { JSONObject(optionsJson) } catch (e: Exception) { JSONObject() }
        val method = opt.optString("method", "GET")
        val headers = opt.optJSONObject("headers")
        val bodyStr = opt.optString("body", "")
        return try {
            val b = okhttp3.Request.Builder().url(url)
            headers?.let { h -> val it=h.keys(); while(it.hasNext()){val k=it.next();b.header(k,h.optString(k))} }
            val req = if (method.equals("POST", true)) {
                var ct = "application/json; charset=utf-8"
                headers?.let { h -> val it=h.keys(); while(it.hasNext()){val k=it.next();if(k.equals("Content-Type",true))ct=h.optString(k)} }
                val media = ct.toMediaType()
                b.post(bodyStr.toRequestBody(media)).build()
            } else b.build()
            client.newCall(req).execute().use { r ->
                val text = (r.body as okhttp3.ResponseBody?)?.string() ?: ""
                val resp = JSONObject().put("status", r.code).put("body", text).put("headers", JSONObject())
                Pair(null, resp.toString())
            }
        } catch (e: Exception) {
            Pair(JSONObject().put("message", e.message ?: "network error").toString(), null)
        }
    }

    suspend fun loadPlugin(file: File): Plugin? = withContext(Dispatchers.Main) {
        if (!file.exists()) return@withContext null
        lastError = null
        val idx = plugins.size
        try {
            webView.evaluateJavascript(BOOTSTRAP, null)
            val code = file.readText(Charsets.UTF_8)
            val script = "window.__handlers[$idx]={};window.__sources[$idx]={};(function(){var globalThis=window;globalThis.lx=window.__makeLx($idx);$code})();"
            webView.evaluateJavascript(script, null)
            // 触发 inited 处理器（插件在此注册 sources）
            webView.evaluateJavascript("try{var h=window.__handlers[$idx]&&window.__handlers[$idx]['inited'];if(typeof h==='function')h({});}catch(e){}", null)
            kotlinx.coroutines.delay(120)
            // 用 ValueCallback 直接读 window.__sources[idx]，不依赖 NativeBridge.result 单次通道（多插件时易被抢占导致空）
            val direct = evalJson("JSON.stringify(window.__sources[$idx]||{})")
            val sources = try {
                val o = JSONObject(direct); (0 until o.length()).map { o.names()?.getString(it) ?: "" }
            } catch (e: Exception) { emptyList() }
            Log.d(TAG, "loadPlugin[${file.name}] sources=${sources.joinToString(",")} raw=$direct")
            Plugin(file.name, file.nameWithoutExtension, sources, idx).also { plugins.add(it) }
        } catch (e: Throwable) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            Log.e(TAG, "loadPlugin ${file.name}:${e.message}", e)
            null
        }
    }

    suspend fun loadPluginDiagnostic(file: File): Pair<Plugin?, String> {
        val p = loadPlugin(file)
        return Pair(p, lastError ?: "无错误")
    }

    suspend fun search(plugin: Plugin, source: String, keyword: String, page: Int): JSONObject? = withContext(Dispatchers.Main) {
        try {
            val info = JSONObject().put("keyword", keyword).put("page", page).put("limit", 20)
            val payload = JSONObject().put("action", "search").put("source", source).put("info", info).toString()
            val r = callHandler(plugin, payload) ?: return@withContext null
            if (r.optBoolean("ok", false)) {
                when (val d = r.opt("data")) {
                    is org.json.JSONArray -> JSONObject().put("data", d)
                    is JSONObject -> d
                    is String -> try { JSONObject(d) } catch (e: Exception) { JSONObject().put("data", d) }
                    else -> JSONObject().put("data", d.toString())
                }
            } else r
        } catch (e: Exception) { JSONObject().put("error", e.message ?: "error") }
    }

    suspend fun musicUrl(plugin: Plugin, source: String, musicInfo: JSONObject, quality: String): JSONObject? = withContext(Dispatchers.Main) {
        try {
            // LX 插件约定：handleMusicUrl 读 info.musicInfo（歌曲信息含 meta）与 info.type（音质）。
            // 之前传平铺的 {id,name,quality} 导致插件拿不到 musicInfo，全部解析失败 → 回退云端试听。
            val info = JSONObject()
                .put("musicInfo", musicInfo)
                .put("type", quality)
            val payload = JSONObject().put("action", "musicUrl").put("source", source).put("info", info).toString()
            val r = callHandler(plugin, payload) ?: return@withContext null
            if (r.optBoolean("ok", false)) {
                when (val d = r.opt("data")) {
                    is JSONObject -> d
                    is String -> try { JSONObject(d) } catch (e: Exception) { JSONObject().put("url", d) }
                    else -> JSONObject().put("raw", d.toString())
                }
            } else r
        } catch (e: Exception) { JSONObject().put("error", e.message ?: "error") }
    }

    private suspend fun callHandler(plugin: Plugin, payload: String): JSONObject? = withContext(Dispatchers.Main) {
        val json = awaitJs("__callHandler(${plugin.index}, ${payload.jsQuote()})")
        if (json.isBlank() || json == "null") null else try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** 用 WebView ValueCallback 直接取 JS 表达式返回值（不走 NativeBridge.result 通道） */
    private suspend fun evalJson(script: String): String = withContext(Dispatchers.Main) {
        val d = CompletableDeferred<String>()
        webView.evaluateJavascript(script) { v ->
            // v 是 JSON 字面量字符串（如 "\"{...}\""），需剥离外层引号
            val unq = try { org.json.JSONTokener(v).nextValue() as? String ?: v } catch (e: Exception) { v }
            if (!d.isCompleted) d.complete(unq)
        }
        try { withTimeout(5000) { d.await() } } catch (e: Exception) { "{}" }
    }

    private suspend fun awaitJs(script: String): String = withContext(Dispatchers.Main) {
        try { withTimeout(5000) { webReady.await() } } catch (e: Exception) {}
        val d = CompletableDeferred<String>()
        pendingResult = d
        webView.evaluateJavascript(script, null)
        try { withTimeout(30000) { d.await() } } finally { pendingResult = null }
    }

    fun loadedPlugins(): List<Plugin> = plugins.toList()
    fun close() { try { webView.destroy() } catch (e: Exception) {} }
    private fun String.jsQuote(): String = JSONObject.quote(this)

}