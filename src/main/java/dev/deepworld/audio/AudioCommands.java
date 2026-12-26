package dev.deepworld.audio;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.network.chat.Component;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** {@code /deepworld audio}. */
public final class AudioCommands {
	/** Chat isn't the place for more; the log has them all. */
	private static final int MOST_SHOWN = 15;

	private AudioCommands() {
	}

	public static LiteralArgumentBuilder<CommandSourceStack> command() {
		return Commands.literal("audio")
			.then(Commands.literal("check").executes(context -> load(context.getSource(), false)))
			.then(Commands.literal("reload").executes(context -> load(context.getSource(), true)))
			.then(Commands.literal("play")
				.then(Commands.argument("name", StringArgument.greedyString())
					.executes(context -> {
						var player = context.getSource().getPlayerOrException();
						String name = StringArgument.getString(context, "name").strip();
						if (name.equals("off")) {
							DeepAudio.normal(player);
							context.getSource().sendSuccess(() -> Component.literal("Back to normal"), false);
							return 1;
						}
						String problem = DeepAudio.play(player, name);
						if (problem != null) {
							context.getSource().sendFailure(Component.literal(problem));
							return 0;
						}
						return 1;
					})))
			.then(Commands.literal("stop").executes(context -> {
				DeepAudio.silence(context.getSource().getPlayerOrException());
				context.getSource().sendSuccess(() -> Component.literal("Silence, until /deepworld audio play off"), false);
				return 1;
			}))
			.then(Commands.literal("depth")
				.then(Commands.literal("off").executes(context -> {
					DeepAudio.normal(context.getSource().getPlayerOrException());
					context.getSource().sendSuccess(() -> Component.literal("Back to normal"), false);
					return 1;
				}))
				.then(Commands.argument("y", IntegerArgument.integer(-2032, -65)).executes(context -> {
					int y = IntegerArgument.getInteger(context, "y");
					String problem = DeepAudio.depth(context.getSource().getPlayerOrException(), y);
					if (problem != null) {
						context.getSource().sendFailure(Component.literal(problem));
						return 0;
					}
					context.getSource().sendSuccess(() -> Component.literal("Scenes play as if you were at Y " + y + ", until /deepworld audio depth off"), false);
					return 1;
				})))
			.then(Commands.literal("now").executes(context -> {
				String text = DeepAudio.now(context.getSource().getPlayerOrException());
				context.getSource().sendSuccess(() -> dev.deepworld.worldgen.DebugChat.auto(text), false);
				return 1;
			}));
	}

	private static int load(CommandSourceStack source, boolean use) {
		source.sendSuccess(() -> Component.literal(use ? "Reading the audio folder..." : "Checking the audio folder...").withStyle(ChatFormatting.GRAY), false);
		DeepAudio.load(source.getServer(), use, text -> source.sendSuccess(() -> text, false));
		return 1;
	}

	/** Says how a reading went: a heading, then the problems, errors first. */
	static void report(AudioFolder folder, boolean use, Consumer<Component> answer) {
		List<AudioProblem> problems = folder.problems().stream()
			.sorted(Comparator.comparing((AudioProblem problem) -> !problem.error()).thenComparingInt(AudioProblem::line)).toList();
		long errors = problems.stream().filter(AudioProblem::error).count();
		long warnings = problems.size() - errors;
		for (AudioProblem problem : problems) {
			dev.deepworld.DeepWorld.LOGGER.info("Deep World audio: {}: {}", problem.error() ? "mistake" : "note", problem);
		}
		AudioSettings settings = folder.settings();
		var text = Component.empty();
		if (errors > 0) {
			text.append(Component.literal(count(errors, "mistake") + (use ? ". Nothing was changed: the last good settings stay in use." : " to fix.")).withStyle(ChatFormatting.RED));
		} else {
			text.append(Component.literal((use ? "In use: " : "All good: ") + count(settings.scenes.size(), "scene") + ", " + count(settings.cues.size(), "cue") + ", "
				+ count(settings.beds.size(), "bed") + ", " + count(folder.files().size(), "file") + ".").withStyle(ChatFormatting.GREEN));
		}
		if (warnings > 0) {
			text.append(Component.literal(" " + count(warnings, "note") + ".").withStyle(ChatFormatting.YELLOW));
		}
		for (AudioProblem problem : problems.subList(0, Math.min(MOST_SHOWN, problems.size()))) {
			text.append(Component.literal("\n- " + problem).withStyle(problem.error() ? ChatFormatting.RED : ChatFormatting.YELLOW));
		}
		if (problems.size() > MOST_SHOWN) {
			text.append(Component.literal("\nand " + (problems.size() - MOST_SHOWN) + " more in the server log").withStyle(ChatFormatting.GRAY));
		}
		answer.accept(text);
	}

	private static String count(long count, String what) {
		return count + " " + what + (count == 1 ? "" : "s");
	}
}
