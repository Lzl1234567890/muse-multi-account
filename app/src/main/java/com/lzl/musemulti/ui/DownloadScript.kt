package com.lzl.musemulti.ui

import org.json.JSONObject

/**
 * 在创建临时地址的文档内读取文件，不向网页暴露原生接口。
 * 每次取走一个结果才读取下一段，避免视频被整体转成 Base64。
 * 页面可以修改脚本状态，原生端仍须校验大小、类型和每段数据。
 */
internal object DownloadScript {
    private fun quote(value: String) = JSONObject.quote(value)
        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    private fun slot(key: String) = quote("__museDownload_$key")

    // 直接发起 fetch，返回前不能等待微任务，否则网页可能已 revokeObjectURL。
    private val request = """
        function startFetch(url) {
          const controller = typeof AbortController === 'function' ? new AbortController() : null;
          const options = {credentials:'omit', redirect:'error'};
          if (controller) options.signal = controller.signal;
          const response = fetch(url, options).catch(function() { return null; });
          return {response:response, abort:function() { if (controller) controller.abort(); }};
        }
    """.trimIndent()

    /** 仅短暂保留 blob 下载响应，等待原生下载回调。不会主动消费响应体或写入文件。 */
    val install: String = """
        (function() {
          if (document.__museBlobDownloads) return true;
          $request
          const pending = new Map();
          function take(url) {
            const item = pending.get(url);
            if (item) {
              clearTimeout(item.timer);
              pending.delete(url);
            }
            return item;
          }
          function discard(url) {
            const item = take(url);
            if (item) item.abort();
          }
          function capture(link) {
            try {
              if (!(link instanceof HTMLAnchorElement) || !link.hasAttribute('download')) return;
              const url = link.href;
              if (!/^blob:/i.test(url) || url.length > 2048 || pending.has(url)) return;
              if (pending.size >= 2) discard(pending.keys().next().value);
              const item = startFetch(url);
              item.timer = setTimeout(function() { discard(url); }, 15000);
              pending.set(url, item);
            } catch (_) {}
          }
          Object.defineProperty(document, '__museBlobDownloads', {value:{take:take}});
          window.addEventListener('pagehide', function() {
            pending.forEach(function(_, url) { discard(url); });
          });
          window.addEventListener('click', function(e) {
            const target = e.target;
            if (target && target.closest) capture(target.closest('a[download]'));
          }, true);
          // 未插入文档的 a.click() 不会冒泡到 window。仍由网页执行原点击行为。
          try {
            const proto = HTMLAnchorElement.prototype;
            const click = proto.click;
            Object.defineProperty(proto, 'click', {
              configurable:true, writable:true,
              value:function() {
                if (!this.isConnected) capture(this);
                return click.apply(this, arguments);
              }
            });
          } catch (_) {}
          return true;
        })()
    """.trimIndent()

    // 只把参数拼在末尾，避免 trimIndent 反复复制可能很长的 data: 地址。
    private val start = """
        (function(key, url) {
          if (key in window || !/^(blob|data):/i.test(url)) return false;
          $request
          let request = null;
          let file = null, reader = null, offset = 0, closed = false, timer;
          let result = {state:'wait'};
          function close() {
            if (closed) return;
            closed = true;
            clearTimeout(timer);
            if (window[key] === job) delete window[key];
            file = result = null;
            if (request) request.abort();
            if (reader) reader.abort();
            reader = null;
          }
          function renew() {
            clearTimeout(timer);
            timer = setTimeout(close, 120000);
          }
          function fail(code) {
            if (closed) return;
            file = reader = null;
            result = {state:'error', code:code};
          }
          function next() {
            if (offset === file.size) {
              file = null;
              result = {state:'done'};
              return;
            }
            result = {state:'wait'};
            try {
              const end = Math.min(offset + 256 * 1024, file.size);
              reader = new FileReader();
              reader.onerror = reader.onabort = function() { fail('read'); };
              reader.onload = function() {
                if (closed) return;
                const data = reader.result;
                reader = null;
                const comma = typeof data === 'string' ? data.indexOf(',') : -1;
                if (comma < 0) return fail('read');
                offset = end;
                result = {state:'chunk', data:data.slice(comma + 1)};
              };
              reader.readAsDataURL(file.slice(offset, end));
            } catch (_) { fail('read'); }
          }
          function read() {
            renew();
            const value = result;
            if (value.state === 'meta' || value.state === 'chunk') next();
            return value;
          }
          const job = {read:read, close:close};
          Object.defineProperty(window, key, {value:job, configurable:true});
          renew();
          try {
            const cache = document.__museBlobDownloads;
            request = (cache && cache.take(url)) || startFetch(url);
            request.response.then(function(response) {
              if (closed || !response || !response.ok) return fail('fetch');
              return response.blob();
            }).then(function(blob) {
              request = null;
              if (closed || !blob) return;
              file = blob;
              result = {state:'meta', size:file.size, mime:file.type};
            }).catch(function() { fail('fetch'); });
          } catch (_) { fail('fetch'); }
          return true;
        })(
    """.trimIndent()

    fun open(key: String, url: String): String = start + slot(key) + "," + quote(url) + ")"

    fun read(key: String): String =
        "(function(j){return j ? j.read() : {state:'error',code:'expired'};})(window[${slot(key)}])"

    fun close(key: String): String =
        "(function(j){if(j) j.close(); return true;})(window[${slot(key)}])"
}
