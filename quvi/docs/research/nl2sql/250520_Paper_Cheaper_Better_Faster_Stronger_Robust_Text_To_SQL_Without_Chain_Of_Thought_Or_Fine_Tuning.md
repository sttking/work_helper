# Cheaper, Better, Faster, Stronger: Robust Text-to-SQL without Chain-of-Thought or Fine-Tuning

**Source** arXiv preprint · 2025-05-20 · [original](https://arxiv.org/abs/2505.14174) · Yusuf Denizay Dönder, Derek Hommel, Andrea W Wen-Yi, David Mimno, Unso Eun Seo Jo
**Difficulty** L1 · **Verdict** KEEP

## Abstract

The paper asks whether the accuracy LLMs bring to text-to-SQL is worth what state-of-the-art pipelines pay for it. Many top approaches lean on task-agnostic techniques: chain-of-thought, self-consistency and fine-tuning. At inference these can mean over a hundred reasoning LLM calls per question, with average costs reported as high as **$0.46 per query**, while fine-tuning runs to thousands of dollars up front. The proposed alternative, **N-rep consistency**, reaches BIRD scores similar to those more expensive methods at **$0.039 per query**. Instead of sampling many answers from one prompt, N-rep feeds the model multiple *representations* of the same schema, so the weakness of any single representation is covered by the others. That robustness is what lets the method use smaller, cheaper models with no reasoning traces and no fine-tuning. The authors claim N-rep is, to their knowledge, the best-performing text-to-SQL approach within its cost range. The v2 revision dates from April 2026; the filename carries the original May 2025 submission.
