import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;

/** 用独立真实 TCP listener 验证半关闭传输、目标重启及误配置拒绝。 */
final class RehearsalRelayCheck {
    private static final String LOOPBACK = "127.0.0.1";

    private static ServerSocket listener(int port) throws Exception {
        var socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(LOOPBACK, port));
        return socket;
    }

    public static void main(String[] args) throws Exception {
        try {
            RehearsalRelay.premain("arbitrary-service");
            throw new AssertionError("未拒绝未知服务");
        } catch (IllegalArgumentException expected) {
            // Compose 不能为未登记的服务提供任意路由。
        }
        checkBatchRoutes();
        int relayPort;
        try (var unused = listener(0)) {
            relayPort = unused.getLocalPort();
        }
        int backendPort;
        try (var backend = listener(0)) {
            backendPort = backend.getLocalPort();
            var route = Class.forName("RehearsalRelay$Route");
            var create = route.getDeclaredConstructor(String.class, int.class, String.class, int.class);
            var bind = RehearsalRelay.class.getDeclaredMethod("bind", route);
            create.setAccessible(true);
            bind.setAccessible(true);
            bind.invoke(null, create.newInstance(LOOPBACK, relayPort, LOOPBACK, backendPort));
            round(backend, relayPort, "first");
        }
        try (var offline = new Socket(LOOPBACK, relayPort)) {
            offline.setSoTimeout(2500);
            if (offline.getInputStream().read() != -1) {
                throw new AssertionError("依赖中断时未按连接关闭交还给上层");
            }
        }
        try (var recovered = listener(backendPort)) {
            round(recovered, relayPort, "recovered");
        }
        System.out.println("relay: allowlist, batch dependencies, half-close, stop and recovery passed");
    }

    /** 目录和媒体与搜索、图谱共用 Broker，必须事先在启动角色中登记。 */
    private static void checkBatchRoutes() throws Exception {
        var roles = RehearsalRelay.class.getDeclaredField("ROLES");
        roles.setAccessible(true);
        var dependencies = (Map<?, ?>) roles.get(null);
        for (String role : List.of("catalog", "resource")) {
            if (!(dependencies.get(role) instanceof List<?> routes) || !routes.contains("rocketmq")) {
                throw new AssertionError("批次消费者中继检查失败：" + role);
            }
        }
    }

    private static void round(ServerSocket backend, int relayPort, String expected) throws Exception {
        var exchange = new FutureTask<Void>(() -> {
            try (var accepted = backend.accept()) {
                accepted.setSoTimeout(2000);
                var input = accepted.getInputStream().readAllBytes();
                accepted.getOutputStream().write(input);
            }
            return null;
        });
        Thread.ofVirtual().start(exchange);
        try (var connection = new Socket(LOOPBACK, relayPort)) {
            connection.setSoTimeout(2000);
            connection.getOutputStream().write(expected.getBytes(StandardCharsets.UTF_8));
            connection.shutdownOutput();
            var response = new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!expected.equals(response)) {
                throw new AssertionError("中继丢失半关闭后的回执");
            }
        }
        exchange.get();
    }
}
