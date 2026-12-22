import me.lucko.spark.proto.SparkSamplerProtos.SamplerData;
import me.lucko.spark.proto.SparkSamplerProtos.StackTraceNode;
import me.lucko.spark.proto.SparkSamplerProtos.ThreadNode;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Reads a .sparkprofile locally (no upload) and prints, per thread matching a filter, the methods
 * with the most self time and the most inclusive time, plus Deep World's own methods by inclusive time.
 *
 *   java -cp run-test/mods/spark-*.jar tools/profile/SparkReport.java <file.sparkprofile> [threadFilter] [top]
 */
public class SparkReport {
	private static int window = -1;

	public static void main(String[] args) throws Exception {
		SamplerData data = SamplerData.parseFrom(ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))));
		String filter = args.length > 1 ? args[1] : "Server thread";
		int top = args.length > 2 ? Integer.parseInt(args[2]) : 25;
		// Optional 4th argument: only count one time window (spark's windows are minutes; "list" prints them).
		String windowArg = args.length > 3 ? args[3] : null;
		List<Integer> windows = data.getTimeWindowsList();
		if ("list".equals(windowArg)) {
			for (int i = 0; i < windows.size(); i++) {
				var stats = data.getTimeWindowStatisticsMap().get(windows.get(i));
				System.out.printf("window %d = %s  mspt median %.1f max %.1f  ticks %d%n", i,
					java.time.Instant.ofEpochSecond(windows.get(i) * 60L), stats == null ? 0 : stats.getMsptMedian(),
					stats == null ? 0 : stats.getMsptMax(), stats == null ? 0 : stats.getTicks());
			}
			return;
		}
		window = windowArg == null ? -1 : Integer.parseInt(windowArg);
		var meta = data.getMetadata();
		System.out.printf("Profile %s: %d threads, interval %d us%n", args[0], data.getThreadsCount(), meta.getInterval());
		for (ThreadNode thread : data.getThreadsList()) {
			if (!thread.getName().contains(filter)) {
				continue;
			}
			List<StackTraceNode> nodes = thread.getChildrenList();
			double total = sum(thread.getTimesList());
			System.out.printf("%n== %s: %.1f s sampled ==%n", thread.getName(), total / 1000.0);
			Map<String, Double> self = new HashMap<>();
			Map<String, Double> inclusive = new HashMap<>();
			for (int root : thread.getChildrenRefsList()) {
				walk(nodes, root, new ArrayDeque<>(), self, inclusive);
			}
			print("Self time", self, total, top, null);
			print("Inclusive time", inclusive, total, top, null);
			print("Deep World methods (inclusive)", inclusive, total, top, "dev.deepworld");
		}
	}

	private static double walk(List<StackTraceNode> nodes, int index, Deque<String> stack,
		Map<String, Double> self, Map<String, Double> inclusive) {
		StackTraceNode node = nodes.get(index);
		String name = node.getClassName() + "." + node.getMethodName();
		double time = sum(node.getTimesList());
		if (!stack.contains(name)) {
			inclusive.merge(name, time, Double::sum);
		}
		stack.push(name);
		double children = 0;
		for (int child : node.getChildrenRefsList()) {
			children += sum(nodes.get(child).getTimesList());
			walk(nodes, child, stack, self, inclusive);
		}
		stack.pop();
		self.merge(name, Math.max(0, time - children), Double::sum);
		return time;
	}

	private static void print(String title, Map<String, Double> map, double total, int top, String prefix) {
		System.out.println("-- " + title);
		map.entrySet().stream()
			.filter(e -> prefix == null || e.getKey().startsWith(prefix))
			.sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
			.limit(top)
			.forEach(e -> System.out.printf("  %5.1f%%  %8.1f s  %s%n", 100 * e.getValue() / total, e.getValue() / 1000.0, e.getKey()));
	}

	private static double sum(List<Double> times) {
		if (window >= 0) {
			return window < times.size() ? times.get(window) : 0;
		}
		double s = 0;
		for (double t : times) {
			s += t;
		}
		return s;
	}
}
