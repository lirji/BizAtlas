import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;

/** 保留现有回环校验，将隔离容器内的连接固定到同一验收网络的依赖。 */
public final class RehearsalRelay {
    private static final String LOOPBACK = "127.0.0.1";
    private static final String PRIVATE_LISTENER = "0.0.0.0";
    private static final String OIDC_PORT = "ACCEPTANCE_KEYCLOAK_PORT";
    private static final int CONNECT_MILLIS = 2500;
    private static final int IDLE_MILLIS = 420_000;
    private static final Semaphore CONNECTIONS = new Semaphore(192);
    private static final ThreadFactory WORKERS = Thread.ofVirtual().name("acceptance-relay-", 0).factory();

    private record Route(String listen, int port, String host, int target) {}

    private static final Map<String, Route> DEPENDENCIES = Map.ofEntries(
            Map.entry("mysql", local(3306, "mysql", 3306)),
            Map.entry("catalog", local(18812, "catalog", 18812)),
            Map.entry("catalog-replica", local(18832, "catalog-replica", 18812)),
            Map.entry("search", local(18813, "search", 18813)),
            Map.entry("authority", local(18814, "authority", 18814)),
            Map.entry("graph", local(18818, "graph", 18818)),
            Map.entry("resource", local(18820, "resource", 18820)),
            Map.entry("planning", local(18822, "planning", 18822)),
            Map.entry("production", local(18824, "production", 18824)),
            Map.entry("assistant", local(18825, "assistant", 28825)),
            Map.entry("elasticsearch", local(19283, "elasticsearch", 9200)),
            Map.entry("neo4j", local(17687, "neo4j", 7687)),
            Map.entry("minio", local(19000, "minio", 9000)),
            Map.entry("rocketmq", local(19876, "rocketmq-nameserver", 9876)),
            Map.entry("xxl-job", local(19885, "xxl-job", 8080)));

    private static final Map<String, List<String>> ROLES = Map.of(
            "gateway", List.of("catalog", "catalog-replica", "search", "authority", "graph", "resource", "planning", "production", "assistant"),
            "catalog", List.of("mysql", "authority", "rocketmq"),
            "search", List.of("catalog", "authority", "elasticsearch", "rocketmq"),
            "authority", List.of("mysql", "production", "rocketmq"),
            "graph", List.of("authority", "neo4j", "rocketmq"),
            "resource", List.of("authority", "minio", "rocketmq"),
            "planning", List.of("mysql", "authority"),
            "production", List.of("mysql", "authority", "assistant"),
            "assistant", List.of("mysql", "catalog", "search", "authority", "graph", "planning", "resource"),
            "projection-reconciliation", List.of("mysql", "elasticsearch", "rocketmq", "xxl-job"));

    private static final Map<String, Route> INGRESS = Map.of(
            "gateway", new Route(PRIVATE_LISTENER, 28811, LOOPBACK, 18811),
            "assistant", new Route(PRIVATE_LISTENER, 28825, LOOPBACK, 18825),
            "projection-reconciliation", new Route(PRIVATE_LISTENER, 29886, LOOPBACK, 19886));

    private RehearsalRelay() {}

    /** 在应用启动前发布固定监听列表。绑定失败会中止，与旧进程争用时不会降级到其他地址。 */
    public static void premain(String role) throws IOException {
        var dependencies = ROLES.get(role);
        if (dependencies == null) {
            throw new IllegalArgumentException("未知的隔离验收服务");
        }
        var routes = new ArrayList<>(dependencies.stream().map(DEPENDENCIES::get).toList());
        if (!"projection-reconciliation".equals(role)) {
            int port = Integer.parseInt(System.getenv().getOrDefault(OIDC_PORT, "28819"));
            if (port < 1024 || port > 65535) {
                throw new IllegalArgumentException("隔离验收发行者端口无效");
            }
            routes.add(local(port, "keycloak", 8080));
        }
        if (INGRESS.containsKey(role)) {
            routes.add(INGRESS.get(role));
        }
        for (Route route : routes) {
            bind(route);
        }
    }

    private static Route local(int port, String host, int target) {
        return new Route(LOOPBACK, port, host, target);
    }

    private static void bind(Route route) throws IOException {
        var server = new ServerSocket();
        server.bind(new InetSocketAddress(route.listen(), route.port()), 64);
        WORKERS.newThread(() -> accept(server, route)).start();
    }

    private static void accept(ServerSocket server, Route route) {
        try (server) {
            while (!server.isClosed()) {
                var client = server.accept();
                if (CONNECTIONS.tryAcquire()) {
                    WORKERS.newThread(() -> connect(client, route)).start();
                } else {
                    client.close();
                }
            }
        } catch (IOException closed) {
            // 内部监听错误应让该验收容器退出，避免运行探针将缺失连接的进程判为就绪。
            System.err.println("隔离验收回环监听失效，端口 " + route.port());
            Runtime.getRuntime().halt(1);
        }
    }

    private static void connect(Socket client, Route route) {
        try (client; var peer = new Socket()) {
            // 每次连接重新解析项目别名，使中间件重建后能连接到新实例。
            peer.connect(new InetSocketAddress(route.host(), route.target()), CONNECT_MILLIS);
            peer.setSoTimeout(IDLE_MILLIS);
            client.setSoTimeout(IDLE_MILLIS);
            var response = WORKERS.newThread(() -> copy(peer, client));
            response.start();
            copy(client, peer);
            // 客户端半关闭后仍需等待对端写完响应。每段读取受空闲期限约束。
            response.join();
        } catch (IOException unavailable) {
            // 断线交还原有调用超时、熔断及重试处理。端点可能在演练中被主动停止。
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            CONNECTIONS.release();
        }
    }

    private static void copy(Socket source, Socket target) {
        try {
            source.getInputStream().transferTo(target.getOutputStream());
            target.shutdownOutput();
        } catch (IOException disconnected) {
            try {
                target.close();
            } catch (IOException ignored) {
                // 对端已断开时关闭仅用于唤醒另一个方向的读取。
            }
        } finally {
            try {
                source.shutdownInput();
            } catch (IOException ignored) {
                // 另一个方向可能先完成断线处理。
            }
        }
    }
}
