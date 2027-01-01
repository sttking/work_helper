# The Unreasonable Effectiveness of Recurrent Neural Networks

**Source** karpathy.github.io (Andrej Karpathy) · 2015-05-21 · [original](http://karpathy.github.io/2015/05/21/rnn-effectiveness/) · Andrej Karpathy (Stanford University)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Character-level RNNs (LSTMs) trained only to predict the next character generate startlingly well-formed Shakespeare, Wikipedia markup, LaTeX, and Linux C source.
- Nobody taught them grammar, indentation, variable scope, or LaTeX command pairing; that structure is inferred from the training data alone.
- The claim: a trivially simple objective buys deep structural understanding — the intellectual origin of Software 2.0 and the GPT line.

## Progression
This post is the starting point of the AF(blog)-K progression. Through a demonstration that a character-level RNN spontaneously learns the structure of Shakespeare, LaTeX, Linux source code, and so on, it provided the intuition that "next token prediction produces a remarkable structural understanding." Later, [「Software 2.0」(171111)](171111_blog_software_2_0_andrej_karpathy.md) develops this insight into the paradigm declaration that "learned weights replace code," and [「Software Is Changing (Again)」](250617_andrej_karpathy_software_is_changing_again.md) extends it to Software 3.0.

- **prev** [Long Short-Term Memory](971115_Long_Short_Term_Memory.md) · 971115
- **next** [Software 2.0](171111_blog_software_2_0_andrej_karpathy.md) · 171111
- **next** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214
- **next** [The Scaling Hypothesis](200528_blog_the_scaling_hypothesis_gwern.md) · 200528
- **next** [Software Is Changing (Again)](250617_andrej_karpathy_software_is_changing_again.md) · 250617
