// Copyright (C) 2004-2025 Artifex Software, Inc.
//
// This file is part of MuPDF.
//
// MuPDF is free software: you can redistribute it and/or modify it under the
// terms of the GNU Affero General Public License as published by the Free
// Software Foundation, either version 3 of the License, or (at your option)
// any later version.
//
// MuPDF is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
// FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
// details.
//
// You should have received a copy of the GNU Affero General Public License
// along with MuPDF. If not, see <https://www.gnu.org/licenses/agpl-3.0.en.html>
//
// Alternative licensing terms are available from the licensor.
// For commercial licensing, see <https://www.artifex.com/> or contact
// Artifex Software, Inc., 39 Mesa Street, Suite 108A, San Francisco,
// CA 94129, USA, for further information.

#include "mupdf/fitz.h"
#include "html-imp.h"

#include <string.h>

static fz_font *
fz_load_html_default_font(fz_context *ctx, fz_html_font_set *set, const char *family, int is_bold, int is_italic)
{
	int is_mono = !strcmp(family, "monospace");
	int is_sans = !strcmp(family, "sans-serif");
	const char *real_family = is_mono ? "Courier" : is_sans ? "Helvetica" : "Charis SIL";
	const char *backup_family = is_mono ? "Courier" : is_sans ? "Helvetica" : "Times";
	int idx = (is_mono ? 8 : is_sans ? 4 : 0) + is_bold * 2 + is_italic;
	if (!set->fonts[idx])
	{
		const unsigned char *data;
		int size;

		data = fz_lookup_builtin_font(ctx, real_family, is_bold, is_italic, &size);
		if (!data)
			data = fz_lookup_builtin_font(ctx, backup_family, is_bold, is_italic, &size);
		if (!data)
			fz_throw(ctx, FZ_ERROR_UNSUPPORTED, "cannot load html font: %s", real_family);
		set->fonts[idx] = fz_new_font_from_memory(ctx, NULL, data, size, 0, 1);
		fz_font_flags(set->fonts[idx])->is_serif = !is_sans;
	}
	return set->fonts[idx];
}

/* Librera: forget what fz_load_html_font answered; a face has been added. */
static void
fz_clear_html_font_memo(fz_context *ctx, fz_html_font_set *set)
{
	int i;
	for (i = 0; i < set->memo_count; i++)
	{
		fz_free(ctx, set->memo[i].family);
		set->memo[i].family = NULL;
	}
	set->memo_count = 0;
	set->memo_next = 0;
}

/* Librera: remember a face that would not load, so it is not read again. Never throws. */
void
fz_note_failed_html_font_face(fz_context *ctx, fz_html_font_set *set,
	const char *family, int is_bold, int is_italic, int is_small_caps, const char *src)
{
	fz_html_font_face *failed = NULL;
	fz_var(failed);
	fz_try(ctx)
	{
		failed = fz_malloc_struct(ctx, fz_html_font_face);
		failed->src = fz_strdup(ctx, src);
		failed->family = fz_strdup(ctx, family);
		failed->is_bold = is_bold;
		failed->is_italic = is_italic;
		failed->is_small_caps = is_small_caps;
		failed->next = set->failed;
		set->failed = failed;
	}
	fz_catch(ctx)
	{
		if (failed)
		{
			fz_free(ctx, failed->src);
			fz_free(ctx, failed->family);
			fz_free(ctx, failed);
		}
		/* it is only tried again */
	}
}

void
fz_add_html_font_face(fz_context *ctx, fz_html_font_set *set,
	const char *family, int is_bold, int is_italic, int is_small_caps,
	const char *src, fz_font *font)
{
	fz_html_font_face *custom = fz_malloc_struct(ctx, fz_html_font_face);
	fz_font_flags_t *flags;

	fz_clear_html_font_memo(ctx, set);

	flags = fz_font_flags(font);
	if (is_bold && !flags->is_bold)
		flags->fake_bold = 1;
	if (is_italic && !flags->is_italic)
		flags->fake_italic = 1;

	fz_try(ctx)
	{
		custom->font = fz_keep_font(ctx, font);
		custom->src = fz_strdup(ctx, src);
		custom->family = fz_strdup(ctx, family);
		custom->is_bold = is_bold;
		custom->is_italic = is_italic;
		custom->is_small_caps = is_small_caps;
		custom->next = set->custom;
		set->custom = custom;
	}
	fz_catch(ctx)
	{
		fz_drop_font(ctx, custom->font);
		fz_free(ctx, custom->src);
		fz_free(ctx, custom->family);
		fz_rethrow(ctx);
	}
}

static fz_font *
fz_load_html_font_imp(fz_context *ctx, fz_html_font_set *set,
	const char *family, int is_bold, int is_italic, int is_small_caps);

fz_font *
fz_load_html_font(fz_context *ctx, fz_html_font_set *set,
	const char *family, int is_bold, int is_italic, int is_small_caps)
{
	int flags = (is_bold ? 1 : 0) | (is_italic ? 2 : 0) | (is_small_caps ? 4 : 0);
	fz_html_font_memo *memo;
	fz_font *font;
	char *name;
	int i;

	for (i = 0; i < set->memo_count; i++)
		if (set->memo[i].flags == flags && !strcmp(set->memo[i].family, family))
			return set->memo[i].font;

	font = fz_load_html_font_imp(ctx, set, family, is_bold, is_italic, is_small_caps);

	/* Loading it may have added a face, which empties the memo; this answer is the one given
	 * with that face there, so it holds. A copy of the name that cannot be made is no loss. */
	name = fz_malloc_no_throw(ctx, strlen(family) + 1);
	if (!name)
		return font;
	strcpy(name, family);
	if (set->memo_count < (int)nelem(set->memo))
		memo = &set->memo[set->memo_count++];
	else
	{
		memo = &set->memo[set->memo_next];
		set->memo_next = (set->memo_next + 1) % (int)nelem(set->memo);
		fz_free(ctx, memo->family);
	}
	memo->family = name;
	memo->flags = flags;
	memo->font = font;
	return font;
}

static fz_font *
fz_load_html_font_imp(fz_context *ctx, fz_html_font_set *set,
	const char *family, int is_bold, int is_italic, int is_small_caps)
{
	fz_html_font_face *custom;
	const unsigned char *data;
	int best_score = 0;
	fz_font *best_font = NULL;
	fz_font *font;
	int size;

	for (custom = set->custom; custom; custom = custom->next)
	{
		if (!strcmp(family, custom->family))
		{
			int score =
				1 * (is_bold == custom->is_bold) +
				2 * (is_italic == custom->is_italic) +
				4 * (is_small_caps == custom->is_small_caps);
			if (score > best_score)
			{
				best_score = score;
				best_font = custom->font;
			}
		}
	}

	// We found a perfect match!
	if (best_font && best_score == 1 + 2 + 4)
		return best_font;

	// Try to load a perfect match.
	data = fz_lookup_builtin_font(ctx, family, is_bold, is_italic, &size);
	if (!data)
		data = fz_lookup_builtin_font(ctx, family, 0, 0, &size);
	if (data)
	{
		font = fz_new_font_from_memory(ctx, NULL, data, size, 0, 0);
		fz_try(ctx)
			fz_add_html_font_face(ctx, set, family, is_bold, is_italic, 0, "<builtin>", font);
		fz_always(ctx)
			fz_drop_font(ctx, font);
		fz_catch(ctx)
			fz_rethrow(ctx);
		return font;
	}
	else
	{
		font = fz_load_system_font(ctx, family, is_bold, is_italic, 0);
		if (font)
		{
			fz_try(ctx)
				fz_add_html_font_face(ctx, set, family, is_bold, is_italic, 0, "<system>", font);
			fz_always(ctx)
				fz_drop_font(ctx, font);
			fz_catch(ctx)
				fz_rethrow(ctx);
			return font;
		}
	}

	// Use the imperfect match from before.
	if (best_font)
		return best_font;

	// Handle the "default" font aliases.
	if (!strcmp(family, "monospace") || !strcmp(family, "sans-serif") || !strcmp(family, "serif"))
		return fz_load_html_default_font(ctx, set, family, is_bold, is_italic);

	return NULL;
}

fz_html_font_set *fz_new_html_font_set(fz_context *ctx)
{
	return fz_malloc_struct(ctx, fz_html_font_set);
}

void fz_drop_html_font_set(fz_context *ctx, fz_html_font_set *set)
{
	fz_html_font_face *font, *next;
	int i;

	if (!set)
		return;

	font = set->custom;
	while (font)
	{
		next = font->next;
		fz_drop_font(ctx, font->font);
		fz_free(ctx, font->src);
		fz_free(ctx, font->family);
		fz_free(ctx, font);
		font = next;
	}

	for (i = 0; i < (int)nelem(set->fonts); ++i)
		fz_drop_font(ctx, set->fonts[i]);

	/* Librera: the memo, the faces that failed, the stylesheets kept */
	fz_clear_html_font_memo(ctx, set);
	font = set->failed;
	while (font)
	{
		next = font->next;
		fz_free(ctx, font->src);
		fz_free(ctx, font->family);
		fz_free(ctx, font);
		font = next;
	}
	for (i = 0; i < (int)nelem(set->css_cache); ++i)
	{
		fz_free(ctx, set->css_cache[i].key);
		fz_drop_css(ctx, set->css_cache[i].css);
	}

	fz_free(ctx, set);
}
