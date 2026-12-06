package com.battlemage;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Player-facing text, kept in the resource {@code /battlemage-text.properties} rather than in the
 * code, and looked up by its key. A key with no text comes back as itself, so a gap shows plainly.
 */
public final class Txt
{
	private static final Properties TEXT = load();

	private Txt()
	{
	}

	private static Properties load()
	{
		final Properties p = new Properties();
		try (InputStream in = Txt.class.getResourceAsStream("/battlemage-text.properties"))
		{
			if (in != null)
			{
				p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
			}
		}
		catch (IOException ignored)
		{
			// no text file: every lookup shows its key
		}
		return p;
	}

	/** The text for this key. */
	public static String t(String key)
	{
		return TEXT.getProperty(key, key);
	}
}
