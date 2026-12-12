package at.haha007.edenpipes.e2e;

import at.haha007.edenpipes.EdenPipesPlugin;
import at.haha007.edenpipes.index.PackedPos;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Live-server test runner. Starts after EdenPipes, runs Scenarios sequentially on the
 * main thread (build -> timed pulses -> verify -> clear), writes a JSON report to the
 * path in -Deden.e2e.report=... (default ./e2e-report.json), then shuts the server down.
 * A watchdog guarantees shutdown even if a scenario wedges.
 */
public final class E2EPlugin extends JavaPlugin {

    private record Result(String name, boolean pass, List<String> failures) {}

    private final List<Result> results = new ArrayList<>();
    private int scenarioIndex;
    private int tickInScenario;
    private Scenarios.Scenario current;
    private Fixture fixture;
    private boolean finished;
    /** Hard cap: give up and shut down after this many ticks regardless of progress. */
    private static final int WATCHDOG_TICKS = 20 * 180;

    @Override
    public void onEnable() {
        var world = Bukkit.getWorlds().getFirst();
        fixture = new Fixture(world, 0);
        getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onRedstone(BlockRedstoneEvent e) {
                var b = e.getBlock();
                Fixture.log("BlockRedstoneEvent " + b.getType() + "@"
                        + b.getX() + "," + b.getY() + "," + b.getZ()
                        + " " + e.getOldCurrent() + "->" + e.getNewCurrent());
            }
        }, this);
        var scenarios = Scenarios.all();
        Fixture.log("starting " + scenarios.size() + " scenarios in world " + world.getName());

        int[] watchdog = {0};
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (finished) return;
            if (++watchdog[0] > WATCHDOG_TICKS) {
                failCurrent("watchdog timeout");
                finish();
                return;
            }
            tickScenario();
        }, 20L, 1L);

        // Kick off scenario 0 on the next tick so worlds/plugins are fully ready.
        getServer().getScheduler().runTaskLater(this, () -> startNext(scenarios), 1L);
    }

    private java.util.List<Scenarios.Scenario> scenarios;

    private void startNext(java.util.List<Scenarios.Scenario> all) {
        this.scenarios = all;
        if (scenarioIndex >= all.size()) {
            finish();
            return;
        }
        current = all.get(scenarioIndex);
        fixture = new Fixture(fixture.world, scenarioIndex);
        tickInScenario = 0;
        try {
            fixture.reset();
            current.build(fixture);
            Fixture.log("RUN  " + current.name());
        } catch (Throwable t) {
            record(false, List.of("build threw: " + t));
            advance();
        }
    }

    private void tickScenario() {
        if (current == null || finished) return;
        tickInScenario++;
        try {
            Runnable action = fixture.timeline.get(tickInScenario);
            if (action != null) action.run();
        } catch (Throwable t) {
            failCurrent("timeline action at tick " + tickInScenario + " threw: " + t);
            return;
        }
        if (tickInScenario >= current.verifyTick()) {
            Check check = new Check();
            try {
                current.verify(fixture, check);
            } catch (Throwable t) {
                check.failures.add("verify threw: " + t);
            }
            record(check.failures.isEmpty(), check.failures);
            advance();
        }
    }

    private void failCurrent(String why) {
        if (current == null) return;
        record(false, List.of(why));
        Fixture.log("FAIL " + current.name() + ": " + why);
        advance();
    }

    private void record(boolean pass, List<String> failures) {
        results.add(new Result(current.name(), pass, failures));
        Fixture.log((pass ? "PASS " : "FAIL ") + current.name()
                + (failures.isEmpty() ? "" : " -> " + String.join(" | ", failures)));
        // Engine-side diagnostics: distinguishes "no pulse arrived" from "pulse ran, nothing moved".
        if (Bukkit.getPluginManager().getPlugin("EdenPipes") instanceof EdenPipesPlugin ep) {
            var engine = ep.engine();
            var outcome = engine.lastOutcome(fixture.world.getUID(),
                    PackedPos.pack(fixture.ox, Fixture.OY, Fixture.OZ));
            Fixture.log("engine pulsesExecuted=" + engine.pulsesExecuted()
                    + " queued=" + engine.queuedPulses() + " lastOutcome=" + outcome);
        }
    }

    private void advance() {
        current = null;
        scenarioIndex++;
        if (scenarios != null) startNext(scenarios);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        long failed = results.stream().filter(r -> !r.pass()).count();
        String report = buildReport(failed);
        Path out = Path.of(System.getProperty("eden.e2e.report", "e2e-report.json"));
        try {
            if (out.getParent() != null) Files.createDirectories(out.getParent());
            Files.writeString(out, report, StandardCharsets.UTF_8);
            Fixture.log("report written to " + out.toAbsolutePath());
        } catch (IOException e) {
            Fixture.log("FAILED to write report: " + e);
        }
        Fixture.log("done: " + (results.size() - failed) + "/" + results.size() + " passed");
        getServer().getScheduler().runTaskLater(this, Bukkit::shutdown, 5L);
    }

    private String buildReport(long failed) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"total\": ").append(results.size()).append(",\n");
        sb.append("  \"passed\": ").append(results.size() - failed).append(",\n");
        sb.append("  \"failures\": ").append(failed).append(",\n");
        sb.append("  \"results\": [\n");
        for (int i = 0; i < results.size(); i++) {
            Result r = results.get(i);
            sb.append("    {\"name\": \"").append(esc(r.name())).append("\", \"pass\": ").append(r.pass())
                    .append(", \"failures\": [");
            for (int j = 0; j < r.failures().size(); j++) {
                if (j > 0) sb.append(", ");
                sb.append('"').append(esc(r.failures().get(j))).append('"');
            }
            sb.append("]}");
            if (i < results.size() - 1) sb.append(',');
            sb.append('\n');
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
