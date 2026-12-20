// The component library of the admin UI in one import:
//   import { h, icon, list, row, group, openSheet, toast, saveBar, … } from '../components/index.js';
// Documented with examples in ui/README.md. Styles: ui/components.css (prefix `ui-`, no Bootstrap classes needed).

export { h, append, replace, frag, icon, uid, $, $$, setStyle } from '../core/dom.js';
export { configure, tr, trn, hasKey, lang, now, isPhone, reducedMotion } from './base.js';
export { button, busy } from './button.js';
export { group, sectionHeader, list, row, card } from './list.js';
export { field, checkbox, help, setFieldError, fieldProblem, validateForm, wireValidation, clearErrors, formAlert, errorText, applyServerErrors } from './fields.js';
export { openSheet, confirmDialog, actionSheet, trapFocus, focusables, closeAllSheets, hasDirtySheet, followKeyboard } from './sheet.js';
export { toast } from './toast.js';
export { fetchRaw, fetchPng, saveBlob } from './download.js';
export { latestOnly } from './async.js';
export { codePoints, inputMaxLength } from './text.js';
export { saveBar, createDirtyTracker, readForm } from './savebar.js';
export { segmented, filterChips, chip, weekdayPicker } from './choice.js';
export { timeField, parseTime, formatMinutes, toMinutes } from './timefield.js';
export { personMarker, toneColor, toneText, MARKER_STYLES, statusChip, warningChip, normalizeState, battery, emptyState, skeleton, errorState, loadInto, dangerZone } from './display.js';
export { formatDate, formatTime, formatDateTime, formatRelative, formatWeekday, formatWeekdays, formatNumber, formatPercent, isoDay, addDays, toDate, WEEKDAYS } from '../core/format.js';
