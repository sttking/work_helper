// Folders worth closing, picked by their names on this PC (PCF-I8). The names never leave the app's window.
const WORTH = /인사|급여|연봉|평가|징계|개인|사적|비밀|기밀|대외비|비공개|법무|소송|가족|진단|의료|병원|통장|계좌|세금|여권|신분증|인증서|private|personal|confidential|secret|salary|payroll|passport/i;

export const worthClosing = (name: string): boolean => WORTH.test(name.normalize("NFC"));
