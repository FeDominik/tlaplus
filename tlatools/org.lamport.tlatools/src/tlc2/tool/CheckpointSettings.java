// Copyright (c) 2026 Matt Van Horn.

package tlc2.tool;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Supplier;

import tlc2.TLCGlobals;
import tlc2.output.EC;
import tlc2.output.MP;
import tlc2.util.FP64;
import tlc2.value.RandomEnumerableValues;

/**
 * Sidecar written next to the other checkpoint files. Its first line is the
 * revision of the TLC that wrote it. Legacy checkpoints simply do not have
 * this file. Its last line records what the run that wrote the checkpoint has
 * set or made that no part of the checkpoint holds (see
 * {@link NotCheckpointed}).
 */
public class CheckpointSettings {

	/**
	 * What a run can set or make that no part of a checkpoint holds. A run
	 * recovered from the checkpoint would go on without it, so that a
	 * constraint, an invariant or a postcondition that reads it could decide
	 * otherwise than in a run that was never cut. A run records that it has set
	 * or made one of these (see
	 * {@link AbstractChecker#recordNotCheckpointed(NotCheckpointed)}), each
	 * checkpoint it writes from then on records it, and a recovery refuses such
	 * a checkpoint before it reads any part of it.
	 */
	public enum NotCheckpointed {
		/** The values of TLCSet's registers, by number and by name, per worker. */
		REGISTERS("registers", "the values that TLCSet has set in registers"),
		/** The system properties that TLCSet("-D...", v) sets. */
		SYSTEM_PROPERTIES("systemproperties", "the system properties that TLCSet has set"),
		/**
		 * The model values that TLCModelValue makes once the run has started. A
		 * state on the queue stores a model value by the number of its creation,
		 * and a recovered run has not made it.
		 */
		MODEL_VALUES("modelvalues", "the model values that TLCModelValue has made at run time");

		private final String key;
		private final String description;

		NotCheckpointed(final String key, final String description) {
			this.key = key;
			this.description = description;
		}
	}

	private static final String CHECKPOINT_SETTINGS_PREFIX = "settings";
	private static final int CHECKPOINT_SETTINGS_LINES = 6;
	private static final String NOT_CHECKPOINTED_KEY = "notcheckpointed";
	private static final String NOTHING = "none";
	/** Larger than any settings file TLC writes; anything bigger is not metadata. */
	private static final int CHECKPOINT_SETTINGS_MAX_BYTES = 4096;

	private final String metadir;
	private final String fromChkpt;
	private final int workers;
	/** What the run has set or made so far that no part of a checkpoint holds. */
	private final Supplier<Set<NotCheckpointed>> notCheckpointed;

	public CheckpointSettings(String metadir, String fromChkpt, int workers,
			Supplier<Set<NotCheckpointed>> notCheckpointed) {
		this.metadir = metadir;
		this.fromChkpt = fromChkpt;
		this.workers = workers;
		this.notCheckpointed = notCheckpointed;
	}

	/** The settings of a run that sets and makes nothing that no checkpoint holds. */
	public CheckpointSettings(String metadir, String fromChkpt, int workers) {
		this(metadir, fromChkpt, workers, () -> EnumSet.noneOf(NotCheckpointed.class));
	}

	public CheckpointSettings(String directory, int workers) {
		this(directory, directory, workers);
	}

	/**
	 * Write the effective seed, fingerprint, and worker count, and what the run
	 * has set or made so far that no part of a checkpoint holds, to a temporary
	 * sidecar. {@link #commitChkpt()} publishes it.
	 */
	public void beginChkpt() throws IOException {
		final File tmp = checkpointSettingsFile(this.metadir, "tmp");
		try (Writer writer = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
			writer.write(checkpointSettingsText());
		} catch (IOException e) {
			if (!tmp.delete() && tmp.exists()) {
				tmp.deleteOnExit();
			}
			throw e;
		}
	}

	private String checkpointSettingsText() {
		final long poly = FP64.getIrredPoly();
		return "revision=" + TLCGlobals.Version.revisionOrDev() + "\n"
				+ "seed=" + RandomEnumerableValues.getSeed() + "\n"
				+ "fpIndex=" + fingerprintIndex(poly) + "\n"
				+ "fp=" + poly + "\n"
				+ "workers=" + this.workers + "\n"
				+ NOT_CHECKPOINTED_KEY + "=" + format(this.notCheckpointed.get()) + "\n";
	}

	public void commitChkpt() throws IOException {
		commitChkpt(this.metadir);
	}

	private static void commitChkpt(final String dir) throws IOException {
		final File oldChkpt = checkpointSettingsFile(dir, "chkpt");
		final File newChkpt = checkpointSettingsFile(dir, "tmp");
		// A failed move leaves the previous sidecar in place and reports its own cause.
		Files.move(newChkpt.toPath(), oldChkpt.toPath(), StandardCopyOption.ATOMIC_MOVE);
	}

	/**
	 * Finishes a commit that a kill has cut short, from the files alone (see
	 * {@link ModelChecker#CHKPT_COMMIT_MARKER}): the move is atomic, so the
	 * temporary sidecar lies there exactly if the move has not happened.
	 */
	public void finishChkptCommit() throws IOException {
		finishChkptCommit(this.metadir);
	}

	/**
	 * {@link #finishChkptCommit()} for the checkpoint in the given directory,
	 * which a recovery calls before it reads the sidecar.
	 */
	public static void finishChkptCommit(final String dir) throws IOException {
		if (checkpointSettingsFile(dir, "tmp").exists()) {
			commitChkpt(dir);
		}
	}

	private static File checkpointSettingsFile(String dir, String ext) {
		return new File(dir, CHECKPOINT_SETTINGS_PREFIX + "." + ("tmp".equals(ext) ? "tmp.chkpt" : ext));
	}

	/** @return the {@link FP64#Polys} index of {@code poly}, or -1 if it is not in the table */
	private static int fingerprintIndex(final long poly) {
		final long[] polys = FP64.Polys;
		for (int i = 0; i < polys.length; i++) {
			if (polys[i] == poly) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Compare the checkpoint sidecar to this run. A missing sidecar is a legacy
	 * checkpoint and is recovered unchanged. Unreadable or inconsistent metadata
	 * produces a warning and recovery continues with the requested settings.
	 * Genuine I/O failures propagate to the existing fatal recovery handling.
	 * @return the stored settings, or null when the sidecar is absent or could not be checked
	 */
	public Values recover() throws IOException {
		final Values settings = read(this.fromChkpt, true);
		if (settings == null) {
			return null;
		}
		warnIfCheckpointSettingsDiffer(settings);
		return settings;
	}

	/**
	 * Reads what the committed sidecar of the checkpoint in the given directory
	 * records that the checkpoint does not hold. Unlike {@link #recover()}, it
	 * warns about nothing and compares nothing with this run, so that a recovery
	 * can call it before it reads any part of the checkpoint or sets up the run.
	 *
	 * @return the empty set for a legacy checkpoint, which has no sidecar, and for
	 *         a sidecar that cannot be checked, about which {@link #recover()}
	 *         warns
	 */
	public static Set<NotCheckpointed> notCheckpointed(final String fromChkpt) throws IOException {
		final Values settings = read(fromChkpt, false);
		return settings == null ? EnumSet.noneOf(NotCheckpointed.class) : settings.notCheckpointed;
	}

	/**
	 * @return the descriptions of the given ones for a message, such as "the
	 *         values that TLCSet has set in registers and the model values that
	 *         TLCModelValue has made at run time"
	 */
	public static String describe(final Set<NotCheckpointed> notCheckpointed) {
		final StringBuilder text = new StringBuilder();
		int i = 0;
		for (final NotCheckpointed what : notCheckpointed) {
			if (i > 0) {
				text.append(i == notCheckpointed.size() - 1 ? " and " : ", ");
			}
			text.append(what.description);
			i++;
		}
		return text.toString();
	}

	/**
	 * @param warn whether to warn about a sidecar that cannot be checked
	 * @return the stored settings, or null when the sidecar is absent or could not be checked
	 */
	private static Values read(final String dir, final boolean warn) throws IOException {
		final File file = checkpointSettingsFile(dir, "chkpt");
		if (!file.isFile()) {
			return null;
		}
		final byte[] bytes = new byte[CHECKPOINT_SETTINGS_MAX_BYTES + 1];
		int byteLength = 0;
		try (InputStream input = Files.newInputStream(file.toPath())) {
			while (byteLength < bytes.length) {
				final int count = input.read(bytes, byteLength, bytes.length - byteLength);
				if (count == -1) {
					break;
				}
				byteLength += count;
			}
		} catch (NoSuchFileException e) {
			return null;
		}
		if (byteLength > CHECKPOINT_SETTINGS_MAX_BYTES) {
			warnUnverifiableCheckpointSettings(warn, "malformed");
			return null;
		}
		final String text;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes, 0, byteLength)).toString();
		} catch (CharacterCodingException e) {
			warnUnverifiableCheckpointSettings(warn, "malformed");
			return null;
		}
		return parseCheckpointSettings(text, warn);
	}

	private static void warnUnverifiableCheckpointSettings(final boolean warn, final String reason) {
		if (warn) {
			MP.printWarning(EC.TLC_CHECKPOINT_RECOVER_SETTINGS_UNVERIFIABLE, reason);
		}
	}

	/**
	 * @return parsed settings, or null when a warning was already emitted, or
	 *         was due and not asked for
	 */
	private static Values parseCheckpointSettings(final String text, final boolean warn) {
		final String[] rawLines = text.split("\n", -1);
		int lineCount = rawLines.length;
		if (lineCount > 0 && rawLines[lineCount - 1].isEmpty()) {
			lineCount--;
		}
		final String[] lines = new String[lineCount];
		for (int i = 0; i < lines.length; i++) {
			lines[i] = rawLines[i].endsWith("\r") ? rawLines[i].substring(0, rawLines[i].length() - 1) : rawLines[i];
		}
		if (lineCount == 0) {
			warnUnverifiableCheckpointSettings(warn, "truncated");
			return null;
		}
		// The rest of the layout belongs to the TLC revision that wrote the file,
		// so the revision is checked before any other field is interpreted.
		final String revision = parseSettingsString(lines[0], "revision");
		if (revision == null) {
			warnUnverifiableCheckpointSettings(warn, "malformed");
			return null;
		}
		final String currentRevision = TLCGlobals.Version.revisionOrDev();
		if (!revision.equals(currentRevision)) {
			if (warn) {
				MP.printWarning(EC.TLC_CHECKPOINT_RECOVER_REVISION_MISMATCH, new String[] { revision, currentRevision });
			}
			return null;
		}
		if (lineCount < CHECKPOINT_SETTINGS_LINES) {
			warnUnverifiableCheckpointSettings(warn, "truncated");
			return null;
		}
		if (lineCount > CHECKPOINT_SETTINGS_LINES) {
			warnUnverifiableCheckpointSettings(warn, "malformed");
			return null;
		}
		final Long seed = parseSettingsLong(lines[1], "seed");
		final Integer fpIndex = parseSettingsField(lines[2], "fpIndex");
		final Long fp = parseSettingsLong(lines[3], "fp");
		final Integer parsedWorkers = parseSettingsField(lines[4], "workers");
		final Set<NotCheckpointed> notCheckpointed = parseNotCheckpointed(lines[5]);
		if (seed == null || fpIndex == null || fp == null || parsedWorkers == null || notCheckpointed == null) {
			warnUnverifiableCheckpointSettings(warn, "malformed");
			return null;
		}
		if (parsedWorkers.intValue() < 1) {
			warnUnverifiableCheckpointSettings(warn, "invalid workers");
			return null;
		}
		if (fpIndex.intValue() < 0 || fpIndex.intValue() >= FP64.Polys.length
				|| FP64.Polys[fpIndex.intValue()] != fp.longValue()) {
			warnUnverifiableCheckpointSettings(warn, "invalid fingerprint");
			return null;
		}
		return new Values(seed.longValue(), fpIndex.intValue(), fp.longValue(), parsedWorkers.intValue(),
				notCheckpointed);
	}

	/**
	 * @return the set that the line names, or null when the line is not
	 *         {@code notcheckpointed=none} or {@code notcheckpointed=} a list of
	 *         distinct keys
	 */
	private static Set<NotCheckpointed> parseNotCheckpointed(final String line) {
		final String value = parseSettingsString(line, NOT_CHECKPOINTED_KEY);
		if (value == null) {
			return null;
		}
		final Set<NotCheckpointed> result = EnumSet.noneOf(NotCheckpointed.class);
		if (NOTHING.equals(value)) {
			return result;
		}
		for (final String key : value.split(",", -1)) {
			NotCheckpointed found = null;
			for (final NotCheckpointed what : NotCheckpointed.values()) {
				if (what.key.equals(key)) {
					found = what;
				}
			}
			if (found == null || !result.add(found)) {
				return null;
			}
		}
		return result;
	}

	private static String format(final Set<NotCheckpointed> notCheckpointed) {
		if (notCheckpointed.isEmpty()) {
			return NOTHING;
		}
		final StringBuilder text = new StringBuilder();
		for (final NotCheckpointed what : notCheckpointed) {
			if (text.length() > 0) {
				text.append(',');
			}
			text.append(what.key);
		}
		return text.toString();
	}

	/** @return the integer value, or null when the line is not {@code key=integer} */
	private static Integer parseSettingsField(final String line, final String key) {
		final Long parsed = parseSettingsLong(line, key);
		if (parsed == null || parsed.longValue() < Integer.MIN_VALUE || parsed.longValue() > Integer.MAX_VALUE) {
			return null;
		}
		return Integer.valueOf(parsed.intValue());
	}

	/** @return the long value, or null when the line is not {@code key=long} */
	private static Long parseSettingsLong(final String line, final String key) {
		final String value = parseSettingsString(line, key);
		if (value == null) {
			return null;
		}
		try {
			return Long.valueOf(value);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** @return the non-empty value, or null when the line is not {@code key=value} */
	private static String parseSettingsString(final String line, final String key) {
		final String prefix = key + "=";
		if (!line.startsWith(prefix) || line.length() == prefix.length()) {
			return null;
		}
		return line.substring(prefix.length());
	}

	private void warnIfCheckpointSettingsDiffer(final Values original) {
		final long currentPoly = FP64.getIrredPoly();
		final int currentFpIndex = fingerprintIndex(currentPoly);
		final long currentSeed = RandomEnumerableValues.getSeed();
		final int currentWorkers = this.workers;
		final StringBuilder changed = new StringBuilder();
		if (original.seed != currentSeed) {
			appendChangedSetting(changed, "seed");
		}
		if (original.fpIndex != currentFpIndex || original.fp != currentPoly) {
			appendChangedSetting(changed, "fingerprint");
		}
		if (original.workers != currentWorkers) {
			appendChangedSetting(changed, "workers");
		}
		if (changed.length() == 0) {
			return;
		}
		MP.printWarning(EC.TLC_CHECKPOINT_RECOVER_SETTINGS_MISMATCH, new String[] {
				Long.toString(original.seed),
				Integer.toString(original.fpIndex),
				Integer.toString(original.workers),
				Long.toString(original.fp),
				Long.toString(currentSeed),
				Integer.toString(currentFpIndex),
				Integer.toString(currentWorkers),
				Long.toString(currentPoly),
				changed.toString() });
	}

	private static void appendChangedSetting(final StringBuilder changed, final String name) {
		if (changed.length() > 0) {
			changed.append(", ");
		}
		changed.append(name);
	}

	public static final class Values {
		public final long seed;
		public final int fpIndex;
		public final long fp;
		public final int workers;
		/** What the run that wrote the checkpoint has set or made that no part of it holds. */
		public final Set<NotCheckpointed> notCheckpointed;

		Values(long seed, int fpIndex, long fp, int workers, Set<NotCheckpointed> notCheckpointed) {
			this.seed = seed;
			this.fpIndex = fpIndex;
			this.fp = fp;
			this.workers = workers;
			this.notCheckpointed = notCheckpointed;
		}
	}
}
