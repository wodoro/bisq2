/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.wallet.musigd;

import bisq.common.logging.LogSetup;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * At debug level, the HTTP/2 frame logger of grpc-netty writes the first 64 bytes of each message to and from musigd,
 * and the headers with the cookie token. The messages of OpenOrCreateWallet, GetSeedWords, RestoreWallet and
 * SendToAddress carry the wallet password or the seed words. The frame logger must stay off when the user or a test
 * sets the root logger to debug. The check asks the frame logger of grpc's own handler classes, as grpc does before it
 * formats a frame.
 */
class GrpcFrameLoggingTest {
    private static final String SHADED = "io.grpc.netty.shaded.";
    static final List<String> HANDLERS = List.of("NettyClientHandler", "NettyServerHandler");

    @Test
    void logbackXmlKeepsTheFrameLoggerOffWhenTheRootIsAtTrace() throws Exception {
        URL config = LogSetup.class.getResource("/logback.xml");
        assertNotNull(config, "logback.xml of common");
        LoggerContext context = new LoggerContext();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(config);
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(Level.TRACE);
        try {
            for (String handler : HANDLERS) {
                String name = handlerClass(handler).getName();
                assertFalse(context.getLogger(name).isDebugEnabled(), name + " at debug level under logback.xml");
            }
        } finally {
            context.stop();
        }
    }

    private static Class<?> handlerClass(String handler) throws ClassNotFoundException {
        return Class.forName(SHADED + "io.grpc.netty." + handler);
    }

    // grpc-netty-shaded is a runtime dependency only, so its classes are reached by name. Both handlers create their
    // frame logger as new Http2FrameLogger(LogLevel.DEBUG, <handler>.class).
    @SuppressWarnings({"unchecked", "rawtypes"})
    static boolean isFrameLoggerEnabled(String handler) throws ReflectiveOperationException {
        Class<?> logLevel = Class.forName(SHADED + "io.netty.handler.logging.LogLevel");
        Class<?> frameLogger = Class.forName(SHADED + "io.netty.handler.codec.http2.Http2FrameLogger");
        Object debug = Enum.valueOf((Class<? extends Enum>) logLevel, "DEBUG");
        Object instance = frameLogger.getConstructor(logLevel, Class.class).newInstance(debug, handlerClass(handler));
        return (boolean) frameLogger.getMethod("isEnabled").invoke(instance);
    }
}
