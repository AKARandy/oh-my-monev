package id.ohmymonev.android.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Only app-owned HTML runs in this view. API responses remain data, never page content. */
internal object MonevApiTransport {
    suspend fun request(context: Context, method: String, path: String, token: String?): ApiResponse = withContext(Dispatchers.Main) {
        require(path.startsWith("/") && !path.startsWith("//"))
        val response = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<ApiResponse> { continuation ->
                val main = Handler(Looper.getMainLooper())
                val view = WebView(context.applicationContext)
                val closed = AtomicBoolean(false)
                fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    runCatching { CookieManager.getInstance().flush() }
                    view.removeJavascriptInterface("MonevRead")
                    view.stopLoading()
                    view.destroy()
                }
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.allowFileAccess = false
                CookieManager.getInstance().setAcceptCookie(true)
                view.addJavascriptInterface(object {
                    @JavascriptInterface fun result(status: Int, body: String) {
                        main.post {
                            if (closed.get()) return@post
                            close()
                            if (continuation.isActive) continuation.resume(ApiResponse(status, body))
                        }
                    }
                }, "MonevRead")
                continuation.invokeOnCancellation { main.post { close() } }
                view.loadDataWithBaseURL(
                    "https://monev.maganghub.kemnaker.go.id/",
                    buildFetchHtml(method, path, token),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        } ?: throw SocketTimeoutException()
        if (response.status == 0) throw IOException("API connection failed")
        response
    }

    internal fun buildFetchHtml(method: String, path: String, token: String?): String {
        val headers = JSONObject().put("Accept", "application/json")
        token?.let { headers.put("Authorization", "Bearer $it") }
        val url = JSONObject.quote("https://monev-api.maganghub.kemnaker.go.id/api/v1$path").replace("<", "\\u003c")
        val options = JSONObject().put("method", method).put("credentials", "include")
            .put("cache", "no-store").put("redirect", "error").put("headers", headers).toString().replace("<", "\\u003c")
        if (method == "POST" && path == "/auth/refresh") {
            return """
                <html><head><meta charset="UTF-8"></head><body><script>
                (async function(){
                  var LOCK='monev-auth-refresh-lock', CHAN='monev-auth', TTL=15000;
                  function activeLock(){
                    try{
                      var raw=localStorage.getItem(LOCK); if(!raw) return false;
                      var parsed=JSON.parse(raw); return parsed&&parsed.at&&(Date.now()-parsed.at)<TTL;
                    }catch(_){return false;}
                  }
                  function waitPeer(){
                    return new Promise(function(resolve){
                      if(typeof BroadcastChannel==='undefined'){resolve(null);return;}
                      var ch=null, done=false;
                      function finish(tok){
                        if(done) return; done=true;
                        try{if(ch)ch.close();}catch(_){}
                        resolve(tok);
                      }
                      var timer=setTimeout(function(){finish(null);},12000);
                      try{
                        ch=new BroadcastChannel(CHAN);
                        ch.onmessage=function(ev){
                          var d=ev&&ev.data;
                          if(d&&d.type==='token'&&typeof d.token==='string'&&d.token){
                            clearTimeout(timer); finish(d.token);
                          }
                        };
                      }catch(_){clearTimeout(timer); finish(null);}
                    });
                  }
                  if(activeLock()){
                    var peerToken=await waitPeer();
                    if(peerToken){MonevRead.result(200,JSON.stringify({access_token:peerToken}));return;}
                  }
                  var owner='app-'+Date.now()+'-'+Math.random().toString(16).slice(2);
                  try{localStorage.setItem(LOCK,JSON.stringify({owner:owner,at:Date.now()}));}catch(_){}
                  try{
                    var r=await fetch($url,$options);
                    var body=await r.text();
                    if(r.status>=200&&r.status<300){
                      try{
                        var j=JSON.parse(body), tok=j&&(j.access_token||(j.data&&j.data.access_token));
                        if(tok&&typeof BroadcastChannel!=='undefined'){
                          var ch=new BroadcastChannel(CHAN);
                          ch.postMessage({type:'token',token:tok,at:Date.now()});
                          ch.close();
                        }
                      }catch(_){}
                    }
                    MonevRead.result(r.status,body);
                  }catch(e){MonevRead.result(0,'');}
                  finally{
                    try{
                      var cur=localStorage.getItem(LOCK);
                      if(cur&&JSON.parse(cur).owner===owner) localStorage.removeItem(LOCK);
                    }catch(_){}
                  }
                })();
                </script></body></html>
            """.trimIndent()
        }
        return """
            <html><head><meta charset="UTF-8"></head><body><script>
            (async function(){
              try { var r=await fetch($url,$options); MonevRead.result(r.status,await r.text()); }
              catch(e) { MonevRead.result(0,''); }
            })();
            </script></body></html>
        """.trimIndent()
    }
}
