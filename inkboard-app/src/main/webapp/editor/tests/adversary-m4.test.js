// Adversary review M4 (meal plan), round 1.
// The MINOR findings below are fixed and run by default.
import { equal, ok } from './assert.js';
import { entryDraft, MAX_NOTES, MAX_TEXT } from '../../js/mealplan-model.js';

// Server limits (MealEntry.MAX_TEXT_LENGTH / MAX_NOTES_LENGTH, LocalizedName.MAX_LENGTH), in code points.
// The client copied the DB column widths (VARCHAR(400)/VARCHAR(4000), twice the limit for surrogates).
const SERVER_TEXT = 200;
const SERVER_NOTES = 2000;
const SERVER_SLOT_NAME = 40;

export const tests = {
  'MINOR client meal limits equal the server limits (text 200, notes 2000 code points)'() {
    equal(MAX_TEXT, SERVER_TEXT);
    equal(MAX_NOTES, SERVER_NOTES);
  },
  'MINOR a 201-character meal is refused on the phone with the dedicated message, not sent to get a generic 400'() {
    const draft = entryDraft('x'.repeat(SERVER_TEXT + 1), '');
    equal(draft.ok, false);
    equal(draft.error, 'meal.error.textTooLong');
  },
  async 'MINOR slot name inputs are limited to the server limit of 40, not 80'(ctx) {
    const src = await ctx.readText('js/mealplan.js');
    ok(!/maxlength:\s*'80'/.test(src), "mealplan.js sets maxlength '80' on slot name inputs; the server allows 40");
  },
};
