// The product's name in a sentence. quvi-desktop builds this file into the app too, so it imports nothing.

// `{product}` is the deployment's own name for the product, `{productId}` the same as an identifier; `{product|은|는}` adds the
// particle that fits it — after a final consonant the first, after a vowel the second.
const PRODUCT = /\{product(Id)?(?:\|([^|}]+)\|([^|}]+))?\}/g;

export function fillProduct(sentence: string, product: string, id: string = product): string {
  return sentence.replace(PRODUCT, (_hole, isId?: string, afterConsonant?: string, afterVowel?: string) => {
    const name = isId ? id : product;
    if (!afterConsonant || !afterVowel) return name;
    return name + (endsInConsonant(name, afterConsonant.startsWith('\uc73c')) ? afterConsonant : afterVowel);
  });
}

// As the name is read in Korean: a Hangul syllable says it itself; of Latin letters only l, m and n leave a final consonant, and
// "ng"; of digits 0, 1, 3, 6, 7 and 8 do. Before `으로`/`로` a final ㄹ counts as a vowel.
function endsInConsonant(name: string, rieulIsVowel: boolean): boolean {
  const last = name.replace(/[^\p{L}\p{N}]+$/u, '').slice(-2).toLowerCase();
  const code = last.charCodeAt(last.length - 1);
  if (code >= 0xac00 && code <= 0xd7a3) {
    const final = (code - 0xac00) % 28;
    return final !== 0 && !(rieulIsVowel && final === 8);
  }
  if (/[l178]$/.test(last)) return !rieulIsVowel;
  return /(?:ng|[mn036])$/.test(last);
}
