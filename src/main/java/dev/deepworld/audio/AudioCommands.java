package dev.deepworld.audio;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DoubleArgument;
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
					DeepAudio.noDepth(context.getSource().getPlayerOrException());
					context.getSource().sendSuccess(() -> Component.literal("Back to your own depth"), false);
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
			.then(Commands.literal("solo").then(Commands.argument("layer", StringArgument.greedyString())
				.executes(context -> mix(context.getSource(), StringArgument.getString(context, "layer"), true))))
			.then(Commands.literal("mute").then(Commands.argument("layer", StringArgument.greedyString())
				.executes(context -> mix(context.getSource(), StringArgument.getString(context, "layer"), false))))
			.then(Commands.literal("volume").then(Commands.argument("decibels", DoubleArgument.doubleArg(-120, 0))
				.then(Commands.argument("layer", StringArgument.greedyString())
					.executes(context -> volume(context.getSource(), DoubleArgument.getDouble(context, "decibels"), StringArgument.getString(context, "layer"))))))
			.then(Commands.literal("sliders").executes(context -> {
				var player = context.getSource().getPlayerOrException();
				try {
					String url = Sliders.open(player);
					context.getSource().sendSuccess(() -> Component.empty().append(Sliders.link(url))
						.append(Component.literal("\nIn a browser on the computer the server runs on, unless audio_sliders_address in config/deepworld.properties is set. The link is for you only.").withStyle(ChatFormatting.GRAY)), false);
					return 1;
				} catch (java.io.IOException e) {
					context.getSource().sendFailure(Component.literal("Couldn't open the page: " + e.getMessage() + ". Another port can be set as audio_sliders_port in config/deepworld.properties."));
					return 0;
				}
			}))
			.then(Commands.literal("now").executes(context -> {
				String text = DeepAudio.now(context.getSource().getPlayerOrException());
				context.getSource().sendSuccess(() -> dev.deepworld.worldgen.DebugChat.auto(text), false);
				return 1;
			}));
	}

	/** The layers someone means, or an empty list, having said so. */
	private static List<String> layers(CommandSourceStack source, String typed) {
		AudioFolder folder = DeepAudio.inUse();
		if (folder == null) {
			source.sendFailure(Component.literal("No audio is in use. Run /deepworld audio reload and see what it says."));
			return List.of();
		}
		List<String> keys = Mix.find(folder.settings().scenes.values(), typed);
		if (keys.isEmpty()) {
			List<String> all = folder.settings().scenes.values().stream().flatMap(scene -> scene.layers().stream()).map(layer -> Mix.names(layer).getLast()).distinct().toList();
			source.sendFailure(Component.literal("No layer \"" + typed + "\"." + AudioReader.suggest(typed, all) + " There are: " + String.join(", ", all)));
		}
		return keys;
	}

	private static int mix(CommandSourceStack source, String typed, boolean solo) throws CommandSyntaxException {
		Listener listener = DeepAudio.of(source.getPlayerOrException());
		List<String> keys = layers(source, typed);
		if (keys.isEmpty()) {
			return 0;
		}
		Mix mix = listener.mix();
		boolean on = !(solo ? mix.solo() : mix.muted()).containsAll(keys);
		listener.mix(solo ? mix.withSolo(keys, on) : mix.withMuted(keys, on));
		source.sendSuccess(() -> Component.literal((solo ? on ? "Only " : "No longer only " : on ? "Muted " : "Unmuted ") + typed + (on ? ". The same again undoes it; play off undoes all." : "")), false);
		return 1;
	}

	private static int volume(CommandSourceStack source, double decibels, String typed) throws CommandSyntaxException {
		Listener listener = DeepAudio.of(source.getPlayerOrException());
		List<String> keys = layers(source, typed);
		if (keys.isEmpty()) {
			return 0;
		}
		AudioSettings.Volume volume = new AudioSettings.Volume(decibels, List.of());
		listener.mix(listener.mix().withVolume(keys, volume));
		var where = DeepAudio.inUse().settings().scenes.values().stream().flatMap(scene -> java.util.stream.IntStream.range(0, scene.layers().size())
			.filter(i -> keys.contains(Mix.key(scene.name(), i))).mapToObj(i -> "" + scene.layers().get(i).line())).toList();
		source.sendSuccess(() -> Component.literal("Trying it, for you only, until play off. To keep it, in the layer at line " + String.join(" and ", where)
			+ " of audio.toml:\nvolume = " + Sliders.write(volume)), false);
		return 1;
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
