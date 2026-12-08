// node --test web/src/app/core/*.test.mts   (Node 22.18+ reads TypeScript by itself; no package needed)
import { registerHooks } from 'node:module';
import { test } from 'node:test';
import assert from 'node:assert/strict';

// The app imports without « .ts »: try it with the extension.
registerHooks({
  resolve(spec, ctx, next) {
    try {
      return next(spec, ctx);
    } catch (e) {
      if (spec.startsWith('.')) return next(spec + '.ts', ctx);
      throw e;
    }
  },
});

const { strongDir, dirOf, hasRtl, isolate, protect, unprotect, isRtlLang, langTag, LRI, PDI, FSI } = await import('./bidi');

const MIXED = 'يمكنك تحسين CV الخاص بك باستخدام AI.';
const FR_THEN_AR = 'Question : ما هي نقاط قوتك؟';
const AR_LINK = 'زر الموقع https://thenextrole.tech/app/cv للمزيد.';
const AR_NUMBERS = 'خبرة من 2024-2026 في Angular و Spring Boot، الهاتف +216 22 333 444.';
const AR_MAIL = 'راسلنا على contact@nextrole.tn أو اتصل.';

test('direction from the first strong letter', () => {
  assert.equal(strongDir(MIXED), 'rtl');
  assert.equal(strongDir(FR_THEN_AR), 'ltr');
  assert.equal(strongDir('AI يساعدك'), 'ltr');
  assert.equal(strongDir('2026 : سنة جديدة'), 'rtl'); // numbers are weak
  assert.equal(strongDir('42 %'), null);
  assert.equal(dirOf('42 %', 'rtl'), 'rtl');
  assert.equal(strongDir('Développeur'), 'ltr');
  assert.equal(strongDir('الدارجة: نحب نخدم'), 'rtl');
});

test('an isolated value never sets the direction of its sentence', () => {
  assert.equal(strongDir(isolate('Angular') + ' مطور'), 'rtl');
  assert.equal(strongDir(isolate('سارة') + ' a postulé'), 'ltr');
  assert.equal(isolate(''), '');
  assert.equal(isolate(null), '');
  assert.equal(isolate(12), FSI + '12' + PDI);
});

test('links, e-mails and numbers become left-to-right islands in Arabic text only', () => {
  const link = protect(AR_LINK);
  assert.ok(link.includes(LRI + 'https://thenextrole.tech/app/cv' + PDI), link);
  assert.ok(link.endsWith(' للمزيد.'), 'the full stop stays outside the link');

  const nums = protect(AR_NUMBERS);
  assert.ok(nums.includes(LRI + '2024-2026' + PDI), nums);
  assert.ok(nums.includes(LRI + '+216 22 333 444' + PDI), nums);
  assert.ok(nums.includes('Angular'), 'Latin words are left to the bidi algorithm');

  assert.ok(protect(AR_MAIL).includes(LRI + 'contact@nextrole.tn' + PDI));
  assert.equal(protect('Voir https://a.tn/x, 2024-2026.'), 'Voir https://a.tn/x, 2024-2026.', 'French text is left as it is');
  assert.equal(protect('عندي 3 سنين'), 'عندي 3 سنين', 'a lone number needs nothing');
  assert.equal(unprotect(protect(AR_NUMBERS)), AR_NUMBERS);
});

test('languages', () => {
  assert.ok(hasRtl(MIXED));
  assert.ok(!hasRtl('CV et AI'));
  assert.ok(isRtlLang('ar') && isRtlLang('tn') && isRtlLang('ar-TN'));
  assert.ok(!isRtlLang('fr') && !isRtlLang(null));
  assert.equal(langTag('tn'), 'ar-TN');
  assert.equal(langTag('fr'), 'fr');
});
