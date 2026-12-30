package com.local.waylith.port;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.json.*;

/** One cancellable operation, using the workshop proxy. Never attach credentials to an imported URL. */
final class SourceNetwork {
    interface Progress { void report(String text); }
    private final Proxy proxy;
    private final Progress progress;
    private volatile boolean cancelled;
    private final Map<String,Long> requests=new HashMap<>();
    private final Set<String> limited=new HashSet<>();
    SourceNetwork(Proxy proxy, Progress progress) { this.proxy=proxy; this.progress=progress; }
    void cancel() { cancelled=true; }
    void check() {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException("已取消");
    }

    static final class Result {
        String etag="", modified="", hash="";
        byte[] bytes;
        boolean same;
        JSONObject metadata() throws JSONException {
            return new JSONObject().put("etag",etag).put("modified",modified).put("sha256",hash)
                .put("checked",System.currentTimeMillis());
        }
    }

    private void throttle(String host) throws IOException {
        long until;
        synchronized (requests) {
            if (limited.contains(host)) throw new IOException("站点已限流，请稍后重试");
            Long last=requests.get(host);
            until=Math.max(System.currentTimeMillis(),last==null ? 0 : last+350);
            requests.put(host,until);
        }
        try {
            long ms=until-System.currentTimeMillis();
            if (ms>0) Thread.sleep(ms);
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        check();
    }

    private static String header(HttpURLConnection c, String name) {
        String h=c.getHeaderField(name);
        return h==null ? "" : h;
    }

    Result fetch(String address, JSONObject prior, boolean head, File target, int limit) throws Exception {
        try { return request(address,prior,head,target,limit); }
        catch (SocketTimeoutException | SocketException | EOFException ex) {
            check();
            if (target!=null) progress.report("连接中断，正在重试…");
            return request(address,prior,head,target,limit);
        }
    }

    private Result request(String address, JSONObject prior, boolean head, File target, int limit) throws Exception {
        URI uri=ModSources.https(address);
        for (int step=0; step<=5; step++) {
            check();
            String host=uri.getHost();
            throttle(host);
            URL url=uri.toURL();
            HttpURLConnection c=(HttpURLConnection)(proxy==null ? url.openConnection() : url.openConnection(proxy));
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(12000);
                c.setReadTimeout(target==null ? 15000 : 30000);
                c.setUseCaches(false);
                c.setRequestMethod(head ? "HEAD" : "GET");
                c.setRequestProperty("User-Agent","RimeGua-Workshop/1.0");
                c.setRequestProperty("Accept-Encoding","identity");
                if (prior!=null && host.equalsIgnoreCase(ModSources.https(address).getHost())) {
                    if (!prior.optString("etag").isEmpty()) c.setRequestProperty("If-None-Match",prior.optString("etag"));
                    if (!prior.optString("modified").isEmpty()) c.setRequestProperty("If-Modified-Since",prior.optString("modified"));
                }
                int status=c.getResponseCode();
                Result result=new Result();
                if (status==304 && prior!=null) { result.same=true; return result; }
                if (status==301 || status==302 || status==303 || status==307 || status==308) {
                    String link=header(c,"Location");
                    if (link.isEmpty()) throw new IOException("缺少跳转地址");
                    uri=ModSources.https(uri.resolve(link).toString());
                    continue;
                }
                if (status==429 || (status==403 && "0".equals(header(c,"X-RateLimit-Remaining")))) {
                    synchronized (requests) { limited.add(host); }
                    throw new IOException(host+" 请求受限，请稍后重试");
                }
                if (head && (status==405 || status==501)) return result;
                if (status!=200) throw new IOException(host+" · HTTP "+status);
                if (header(c,"Content-Type").toLowerCase(Locale.ROOT).contains("text/html"))
                    throw new IOException("站点返回了网页，请检查直链和代理");
                result.etag=header(c,"ETag");
                result.modified=header(c,"Last-Modified");
                if (head) return result;
                if (c.getContentLengthLong()>limit) throw new IOException("下载文件超过大小限制");
                ByteArrayOutputStream mem=target==null ? new ByteArrayOutputStream() : null;
                try (InputStream input=c.getInputStream();
                     OutputStream out=target==null ? mem : new BufferedOutputStream(new FileOutputStream(target))) {
                    result.hash=copy(input,out,limit,target==null ? null : progress);
                }
                if (mem!=null) result.bytes=mem.toByteArray();
                return result;
            } catch (SocketTimeoutException ex) { throw new SocketTimeoutException(host+" 连接超时"); }
            catch (UnknownHostException | ConnectException ex) { throw new ConnectException("无法连接 "+host+"，请检查工坊代理"); }
            finally { c.disconnect(); }
        }
        throw new IOException("跳转次数过多");
    }

    private String copy(InputStream input,OutputStream out,int limit,Progress progress) throws Exception {
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        byte[] buf=new byte[65536];
        int n, count=0, shown=0;
        while ((n=input.read(buf))!=-1) {
            check();
            if (n>limit-count) throw new IOException("文件大小超限");
            count+=n;
            sha.update(buf,0,n);
            out.write(buf,0,n);
            if (progress!=null && count-shown>=1048576) {
                progress.report("已下载 "+(count>>20)+" MB");
                shown=count;
            }
        }
        check();
        return ModSources.hex(sha.digest());
    }

    Result local(InputStream in) throws Exception {
        if (in==null) throw new IOException("无法打开文件");
        Result r=new Result();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (InputStream file=in) { r.hash=copy(file,bytes,ModSources.LIST_LIMIT,null); }
        r.bytes=bytes.toByteArray();
        return r;
    }

    private JSONObject json(String address) throws Exception {
        Result r=fetch(address,null,false,null,ModSources.LIST_LIMIT);
        try { return new JSONObject(new String(r.bytes,StandardCharsets.UTF_8)); }
        catch (JSONException ex) { throw new IOException("仓库未返回有效 JSON"); }
    }

    String commit(ModSources.Entry e) throws Exception {
        if (e.pinned) return e.ref.toLowerCase(Locale.ROOT);
        String ref=e.ref.isEmpty() ? json(e.repo.api).optString("default_branch") : e.ref;
        if (ref.isEmpty()) throw new IOException("无法确定默认分支");
        JSONObject detail=json(e.repo.commitUrl(ref));
        String id=detail.optString(e.repo.gitlab ? "id" : "sha");
        if (!ModSources.sha(id)) throw new IOException("无法确认提交版本");
        return id.toLowerCase(Locale.ROOT);
    }

    static String compareZip(JSONObject old, Result remote) {
        if (remote.same) return "已是最新";
        String etag=old.optString("etag"), modified=old.optString("modified");
        if (!remote.etag.isEmpty() && !etag.isEmpty()) return remote.etag.equals(etag) ? "已是最新" : "可更新";
        if (!remote.modified.isEmpty() && !modified.isEmpty()) return remote.modified.equals(modified) ? "已是最新" : "可更新";
        return "无法比对 · 可重装";
    }
}
