package eu.nordtal.season.steward.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.javalin.http.Context;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class PushEndpointsTest {

    @Test
    void publicKeyReturnsUnconfiguredStateWithoutThrowing404WhenVapidKeysAreAbsent() {
        final PushEndpoints endpoints = new PushEndpoints(
                ctx -> {
                    throw new AssertionError("session not required for publicKey");
                },
                null,
                null,
                null);
        final AtomicReference<Object> written = new AtomicReference<>();
        final Context ctx = (Context) Proxy.newProxyInstance(
                Context.class.getClassLoader(), new Class<?>[] {Context.class}, (proxy, method, args) -> {
                    if ("json".equals(method.getName()) && args != null && args.length == 1) {
                        written.set(args[0]);
                        return proxy;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        endpoints.publicKey(ctx);

        final PushEndpoints.WebPushPublicKey body = (PushEndpoints.WebPushPublicKey) written.get();
        assertFalse(body.configured());
        assertNull(body.publicKey());
        assertEquals(new PushEndpoints.WebPushPublicKey(false, null), body);
    }
}
