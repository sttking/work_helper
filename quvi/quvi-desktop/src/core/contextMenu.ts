// What the right-click menu of a server page offers. Electron shows none by itself, so without it a person who does not know
// the shortcut cannot copy what they selected.

export type EditRole = "cut" | "copy" | "paste" | "selectAll";

export interface ClickedOn {
  isEditable: boolean;
  selectionText: string;
  editFlags: { canCut: boolean; canCopy: boolean; canPaste: boolean; canSelectAll: boolean };
}

/** Empty where there is nothing to do: no menu then. */
export function menuFor({ isEditable, selectionText, editFlags }: ClickedOn): { role: EditRole; enabled: boolean }[] {
  if (isEditable) {
    return [
      { role: "cut", enabled: editFlags.canCut },
      { role: "copy", enabled: editFlags.canCopy },
      { role: "paste", enabled: editFlags.canPaste },
      { role: "selectAll", enabled: editFlags.canSelectAll },
    ];
  }
  // No "select all" outside a field: it would take the whole console, not the file or the answer that was clicked.
  return selectionText.trim() === "" ? [] : [{ role: "copy", enabled: editFlags.canCopy }];
}
