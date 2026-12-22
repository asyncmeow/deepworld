package dev.deepworld.worldgen;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Colours the plain-text output of the debug commands, so it isn't all white:
 * <ul>
 * <li>the first line of a multi-line message (its heading) is gold;</li>
 * <li>a label before the first ": " on a line is grey;</li>
 * <li>block positions ("x, y, z" or "x y z") are green, in brackets, and clicking one puts a
 * {@code /tp} command for it in the chat box, like {@code /locate} does;</li>
 * <li>other numbers are aqua; "pass"/"PASS" green, "FAIL" red, "not placed"/"not started" yellow.</li>
 * </ul>
 */
public final class DebugChat {
	private static final Pattern TOKENS = Pattern.compile(
		"(?<pos>(?<![\\w.])(-?\\d+)(?:, | )(-?\\d+)(?:, | )(-?\\d+)(?![\\w.]))"
			+ "|(?<good>\\b(?:PASS|pass)\\b)"
			+ "|(?<bad>\\bFAIL\\b)"
			+ "|(?<pending>not placed|not started|not placed yet)"
			+ "|(?<num>(?<![\\w])-?\\d+(?:\\.\\d+)?%?)"
	);

	private DebugChat() {
	}

	public static MutableComponent auto(String text) {
		MutableComponent result = Component.empty();
		String[] lines = text.split("\n", -1);
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				result.append("\n");
			}
			String line = lines[i];
			if (i == 0 && lines.length > 1) {
				result.append(styled(line, ChatFormatting.GOLD));
				continue;
			}
			int colon = line.indexOf(": ");
			if (colon > 0 && colon < 48 && !Character.isDigit(line.strip().isEmpty() ? 'x' : line.strip().charAt(0))) {
				result.append(Component.literal(line.substring(0, colon + 1)).withStyle(ChatFormatting.GRAY));
				line = line.substring(colon + 1);
			}
			result.append(styled(line, ChatFormatting.WHITE));
		}
		return result;
	}

	/** One line, with positions, numbers and status words picked out; the rest in {@code base}. */
	private static MutableComponent styled(String line, ChatFormatting base) {
		MutableComponent out = Component.empty();
		Matcher matcher = TOKENS.matcher(line);
		int last = 0;
		while (matcher.find()) {
			if (matcher.start() > last) {
				out.append(Component.literal(line.substring(last, matcher.start())).withStyle(base));
			}
			if (matcher.group("pos") != null) {
				out.append(position(matcher.group(2), matcher.group(3), matcher.group(4)));
			} else if (matcher.group("good") != null) {
				out.append(Component.literal(matcher.group()).withStyle(ChatFormatting.GREEN));
			} else if (matcher.group("bad") != null) {
				out.append(Component.literal(matcher.group()).withStyle(ChatFormatting.RED));
			} else if (matcher.group("pending") != null) {
				out.append(Component.literal(matcher.group()).withStyle(ChatFormatting.YELLOW));
			} else {
				out.append(Component.literal(matcher.group()).withStyle(ChatFormatting.AQUA));
			}
			last = matcher.end();
		}
		if (last < line.length()) {
			out.append(Component.literal(line.substring(last)).withStyle(base));
		}
		return out;
	}

	/** "[x, y, z]" in green; click to put "/tp @s x y z" in the chat box. */
	public static MutableComponent position(String x, String y, String z) {
		return Component.literal("[" + x + ", " + y + ", " + z + "]").withStyle(style -> style
			.withColor(ChatFormatting.GREEN)
			.withClickEvent(new ClickEvent.SuggestCommand("/tp @s " + x + " " + y + " " + z))
			.withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip"))));
	}
}
