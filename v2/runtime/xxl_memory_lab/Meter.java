import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.management.ObjectName;
import java.io.IOException;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryType;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Timer;
import java.util.TimerTask;
import java.util.regex.Pattern;

/** 只装入隔离的 Admin 进程。采集内存指标，用回环执行器模拟任务应答，不接入业务。 */
public final class Meter {
    private static final Pattern LOG_ID = Pattern.compile("\"logId\"\\s*:\\s*(\\d+)");

    /** 实验的两种架构使用相同观测器，采样间隔为 15 秒。 */
    public static void premain(String ignored) throws IOException {
        if (!"p0".equals(System.getenv("LAB_NAME"))) throw new IOException("仅支持 P0 隔离实验");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 3333), 16);
        server.createContext("/trigger", Meter::trigger);
        server.start();
        new Timer(true).schedule(new TimerTask() {
            @Override public void run() {
                try {
                    sample();
                } catch (Exception ex) {
                    System.out.println("metric error " + ex.getClass());
                }
            }
        }, 1000, 15000);
    }

    /** 只回调本机的合成任务，不回显请求、响应或令牌。 */
    private static void trigger(HttpExchange message) throws IOException {
        var match = LOG_ID.matcher(new String(message.getRequestBody().readNBytes(65536), StandardCharsets.UTF_8));
        if (!match.find()) {
            message.sendResponseHeaders(400, -1);
            message.close();
            return;
        }
        byte[] ok = "{\"code\":200,\"msg\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
        message.sendResponseHeaders(200, ok.length);
        try (var out = message.getResponseBody()) {
            out.write(ok);
        }
        var callback = (HttpURLConnection) new URL("http://127.0.0.1:8080/api/callback").openConnection();
        callback.setReadTimeout(5000);
        callback.setConnectTimeout(2000);
        callback.setRequestProperty("Content-Type", "application/json");
        callback.setRequestProperty("XXL-JOB-APPNAME", "p0");
        callback.setRequestProperty("XXL-JOB-ACCESS-TOKEN", System.getenv("XXL_JOB_ACCESSTOKEN"));
        callback.setDoOutput(true);
        try (var out = callback.getOutputStream()) {
            out.write(("{\"callbackList\":[{\"logId\":" + match.group(1) + ",\"logDateTime\":"
                    + System.currentTimeMillis() + ",\"handleCode\":200,\"handleMsg\":\"P0\"}]}")
                    .getBytes(StandardCharsets.UTF_8));
        }
        try (var in = callback.getInputStream()) {
            in.readNBytes(65536);
        }
    }

    /** JVM 池及 NMT 均按 KiB 记录，线程及 GC 次数为计数。 */
    private static void sample() throws Exception {
        var memory = ManagementFactory.getMemoryMXBean();
        var heap = memory.getHeapMemoryUsage();
        var threads = ManagementFactory.getThreadMXBean();
        var result = new StringBuilder("METER " + System.currentTimeMillis()
                + " heapUsed=" + heap.getUsed() / 1024 + " heapCommit=" + heap.getCommitted() / 1024
                + " nonheap=" + memory.getNonHeapMemoryUsage().getUsed() / 1024
                + " threads=" + threads.getThreadCount() + " started=" + threads.getTotalStartedThreadCount());
        for (var pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.NON_HEAP) {
                result.append(" " + pool.getName().replace(" ", "_") + "=" + pool.getUsage().getUsed() / 1024);
            }
        }
        for (var buffer : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            result.append(" " + buffer.getName().replace(" ", "_") + "=" + buffer.getMemoryUsed() / 1024);
        }
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            result.append(" " + gc.getName() + "=" + gc.getCollectionCount());
        }
        System.out.println(result);
        var server = ManagementFactory.getPlatformMBeanServer();
        var nmt = (String) server.invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"),
                "vmNativeMemory", new Object[]{new String[]{"summary", "scale=KB"}}, new String[]{"[Ljava.lang.String;"});
        System.out.println("NMT " + nmt.replace("\n", ";").replaceAll(" +", " "));
    }
}
