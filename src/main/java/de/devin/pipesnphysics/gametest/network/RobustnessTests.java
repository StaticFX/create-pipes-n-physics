package de.devin.pipesnphysics.gametest.network;

import de.devin.pipesnphysics.PipesNPhysics;
import de.devin.pipesnphysics.api.EndpointApi;
import de.devin.pipesnphysics.api.EndpointFilter;
import de.devin.pipesnphysics.engine.EngineTickHandler;
import de.devin.pipesnphysics.engine.NetworkQuarantine;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static de.devin.pipesnphysics.gametest.GameTestSupport.*;

/** The engine surviving what it cannot control: a network whose tick throws must not take the server down. */
@GameTestHolder(PipesNPhysics.ID)
@PrefixGameTestTemplate(false)
public class RobustnessTests {
    /**
     * A network whose tick THROWS is paused, not fatal: the server keeps ticking, the network's fluid
     * stays exactly where it was, and an edit on it retries at once — after which, the cause gone, it
     * flows again.
     *
     * The throw comes from an {@link EndpointApi} filter, which the solve asks while classifying
     * endpoints — the same position in the tick as a foreign capability provider or an addon mixin into
     * our internals (issue #80), the failures this exists for. Unguarded, the exception escapes the
     * server tick and the GameTest server itself crashes, failing the whole run rather than this test.
     *
     * Own batch: the filter is global for as long as it is registered.
     */
    @GameTest(template = "common/simple_fluid_leveling", templateNamespace = PipesNPhysics.ID,
            timeoutTicks = 300, batch = "networkQuarantine")
    public static void throwingNetworkIsPausedNotFatal(GameTestHelper helper) {
        BlockPos left = new BlockPos(0, 3, 0);
        BlockPos right = new BlockPos(2, 3, 0);
        BlockPos pipe = new BlockPos(1, 1, 0);
        BlockPos poisoned = helper.absolutePos(right);
        AtomicBoolean armed = new AtomicBoolean(true);
        EndpointFilter filter = (level, endpoint, fluid) -> {
            if (armed.get() && endpoint.equals(poisoned)) {
                throw new IllegalStateException("test: a foreign handler blew up mid-solve");
            }
            return true;
        };
        EndpointApi.registerFilter(filter);
        fill(helper, left, 8000);
        drain(helper, right);

        helper.runAtTickTime(60, () -> {
            long now = helper.getLevel().getGameTime();
            BlockPos pipeAbs = helper.absolutePos(pipe);
            if (!NetworkQuarantine.holds(helper.getLevel(), pipeAbs, now)) {
                fail(helper, filter, "the throwing network was not quarantined");
                return;
            }
            if (NetworkQuarantine.describe(helper.getLevel(), Set.of(pipeAbs), now) == null) {
                fail(helper, filter, "a quarantined network has no description for /pipegraph");
                return;
            }
            if (amount(helper, left) != 8000 || amount(helper, right) != 0) {
                fail(helper, filter, "a paused network moved fluid: left " + amount(helper, left)
                        + ", right " + amount(helper, right));
                return;
            }
            // The cause is gone and the player edits the network: it must retry immediately rather
            // than sit out the rest of its backoff.
            armed.set(false);
            EngineTickHandler.markChanged(helper.getLevel(), pipeAbs);
        });
        helper.runAtTickTime(160, () -> {
            try {
                if (NetworkQuarantine.holds(helper.getLevel(), helper.absolutePos(pipe),
                        helper.getLevel().getGameTime())) {
                    helper.fail("an edit did not lift the quarantine");
                    return;
                }
                if (amount(helper, right) <= 0) {
                    helper.fail("the released network never resumed flowing" + dump(helper, pipe));
                    return;
                }
                helper.succeed();
            } finally {
                EndpointApi.removeFilter(filter);
            }
        });
    }

    private static void fail(GameTestHelper helper, EndpointFilter filter, String why) {
        EndpointApi.removeFilter(filter);
        helper.fail(why);
    }
}
