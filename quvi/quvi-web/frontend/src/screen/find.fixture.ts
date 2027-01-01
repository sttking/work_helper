/** jsdom draws nothing: for a finding, what is in the page counts as drawn. */
export function drawsAll(): void {
  Range.prototype.getClientRects = () => [{}] as unknown as DOMRectList;
  Range.prototype.getBoundingClientRect = () => ({ top: 0, bottom: 10, left: 0, right: 10, height: 10 }) as DOMRect;
  Element.prototype.checkVisibility = () => true;
}
