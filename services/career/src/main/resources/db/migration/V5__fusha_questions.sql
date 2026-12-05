-- The questions already saved in Derja become standard Arabic (fusha), like the new ones (user
-- request 2026-11-25). The six fixed questions are swapped one for one; a follow-up still waiting
-- for its answer becomes a short fusha follow-up. Answered follow-ups stay as they were said.
update career.interview_turns set question = 'ما هو العمل الذي تبحث عنه حاليًا؟ وفي أيّ مدينة تودّ أن تعمل؟'
    where question = 'شنوّة الخدمة اللي تلوّج عليها توّا، وفي أنا مدينة تحب تخدم؟';
update career.interview_turns set question = 'حدّثني عن دراستك: الشهادة، والمدرسة أو الجامعة، والسنوات.'
    where question = 'احكيلي على قرايتك: الديبلوم، المدرسة ولا الفاك، والسنين.';
update career.interview_turns set question = 'حدّثني عن آخر تجربة مهنية لك: تربّص، أو عمل، أو مهمّة. ماذا فعلت بالضبط؟'
    where question = 'احكيلي على آخر تجربة عملتها: ستاج، خدمة ولا ميسيون. شنوّة عملت بالضبط؟';
update career.interview_turns set question = 'حدّثني عن مشروع يهمّك: هدفه، ودورك فيه، والأدوات التي استعملتها، والنتيجة.'
    where question = 'احكيلي على بروجي يهمّك: الهدف متاعو، الدور متاعك، الأدوات اللي خدمت بيهم والنتيجة.';
update career.interview_turns set question = 'ما هي الأدوات والمهارات التي تتقنها أكثر؟ وما هي اللغات التي تتحدّثها؟'
    where question = 'شنوّة الأدوات والمهارات اللي تعرفهم خير؟ وشنوّة اللغات اللي تحكيهم؟';
update career.interview_turns set question = 'لنُكمل: ما نوع العقد الذي تفضّله، العمل في المكتب أم عن بُعد، ومتى يمكنك أن تبدأ؟'
    where question = 'باش نكمّلو: شنوّة نوع الكونترا اللي تحب عليه، في البيرو ولا من الدار، ووقتاش تنجم تبدا؟';
update career.interview_turns t set question = 'هل يمكنك أن تضيف بعض التفاصيل؟ مثلًا: أمثلة، أو أدوات، أو نتائج.'
    from career.interviews i
    where i.id = t.interview_id and i.language = 'ar' and t.answer is null and not t.skipped
      and t.question not in ('ما هو العمل الذي تبحث عنه حاليًا؟ وفي أيّ مدينة تودّ أن تعمل؟', 'حدّثني عن دراستك: الشهادة، والمدرسة أو الجامعة، والسنوات.', 'حدّثني عن آخر تجربة مهنية لك: تربّص، أو عمل، أو مهمّة. ماذا فعلت بالضبط؟', 'حدّثني عن مشروع يهمّك: هدفه، ودورك فيه، والأدوات التي استعملتها، والنتيجة.', 'ما هي الأدوات والمهارات التي تتقنها أكثر؟ وما هي اللغات التي تتحدّثها؟', 'لنُكمل: ما نوع العقد الذي تفضّله، العمل في المكتب أم عن بُعد، ومتى يمكنك أن تبدأ؟');
