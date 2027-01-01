# Perceptrons: An Introduction to Computational Geometry

**Source** MIT Press (book) · 1969-01-01 · [original](https://mitpress.mit.edu/9780262534772/perceptrons/) · Marvin Minsky, Seymour Papert (MIT AI Laboratory)
**Difficulty** L4 · **Verdict** CORE

⚠️ **Framing correction (verification, 2026-07-28).** Secondary accounts — this doc included — lead with XOR. That is a **later folkloric reading**: the book discusses XOR only in passing (XOR = parity at n=2). Its actual apparatus is the **"order" of a predicate** — the minimum number of input points any single mask must see — and its two headline results bound the order of **parity** (order = |R|) and **connectedness** (order ≥ Ω(|R|^½)). The results are also conditioned on a **locality/diameter restriction** on the masks, which is exactly what Rosenblatt's unrestricted perceptrons did not have; the book itself acknowledges that networks in general can compute any Boolean function.

⚠️ **The connectedness theorem's numbering is unconfirmed.** This doc previously cited it as "Theorem 5.5" and described it as graph connectivity; the book's predicate is topological connectedness of a figure on the retina, and the numbering could not be confirmed against the text.

⚠️ **Minsky & Papert's position on multi-layer networks is a conjecture, not a proof**, and the field's memory dropped the hedge. Their sentence: *"We consider it to be an important research problem to elucidate (or reject) our intuitive judgment that the extension is sterile."* Relatedly, **the causal claim about the AI winter is disputed** — the authors argued in the 1971 Project MAC report that perceptron research declined from *inherent* problems (no credit-assignment rule better than Rosenblatt's) rather than from their book, and contemporaries (H. D. Block, Bernard Widrow) contested the book's narrow machine class from the start.

## Abstract
A landmark book that **rigorously proves the mathematical limits** of the computational power of the single-layer perceptron. It presents impossibility results as theorems for basic predicates including parity and connectivity, in addition to the inability to learn the XOR function. These proofs triggered the **first AI Winter** (1970s to early 1980s), during which funding and interest in neural network research plummeted; at the same time, by clearly defining the **need for multi-layer networks**, they laid the theoretical foundation for the revival driven by the backpropagation algorithm (1986).

## Progression
- **next** [Deep learning](150528_Deep_Learning.md) · 150528
- **next** [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) · 190313
- **next** [On the Measure of Intelligence](191105_On_The_Measure_Of_Intelligence.md) · 191105
- **next** [Learning representations by back-propagating errors](861009_Learning_Representations_By_Back_Propagating_Errors.md) · 861009
- **next** [Approximation by Superpositions of a Sigmoidal Function](891201_Approximation_By_Superpositions_Of_A_Sigmoidal_Function.md) · 891201
