// Purpose: incident — 2026-12-27: a person could not copy from a file open in the app: right-clicking selected text showed
// nothing, because Electron has no menu of its own there.
import { expect, test } from "vitest";
import { menuFor } from "../src/core/contextMenu";

const flags = { canCut: false, canCopy: true, canPaste: false, canSelectAll: true };

test("selected text of a page can be copied, and nothing there takes the whole console", () => {
  expect(menuFor({ isEditable: false, selectionText: "매출", editFlags: flags })).toEqual([{ role: "copy", enabled: true }]);
});

test("where nothing is selected there is no menu", () => {
  expect(menuFor({ isEditable: false, selectionText: " \n", editFlags: flags })).toEqual([]);
});

test("a text field has the four, each as the page allows it", () => {
  expect(menuFor({ isEditable: true, selectionText: "", editFlags: { canCut: false, canCopy: false, canPaste: true, canSelectAll: true } })).toEqual([
    { role: "cut", enabled: false }, { role: "copy", enabled: false }, { role: "paste", enabled: true }, { role: "selectAll", enabled: true },
  ]);
});
