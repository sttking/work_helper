# GloVe: Global Vectors for Word Representation

**Source** EMNLP 2014 (Stanford NLP) · 2014-10-25 · [original](https://aclanthology.org/D14-1162/) · Jeffrey Pennington, Richard Socher, Christopher Manning (Stanford NLP)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes **GloVe** (Global Vectors), an unsupervised algorithm for learning word vector representations. **After Word2Vec (Mikolov et al., 2013) established dense representations based on local-context prediction, this paper integrates global co-occurrence statistics — beating Skip-gram by 2.6 points at matched size and corpus (71.7 vs 69.1 at 300d/6B), and reaching 75.0% on its larger 42B-token run.** It unifies the strengths of prior count-based methods (LSA) and prediction-based methods (Word2Vec): it exploits the statistical information in the **global word-word co-occurrence matrix** while capturing semantic relationships as a linear structure in vector space. It shows consistent improvements on word similarity and NER as well. 35,000+ citations.

## Progression
- **prev** [A Neural Probabilistic Language Model](030101_A_Neural_Probabilistic_Language_Model.md) · 030101
- **prev** [Efficient Estimation of Word Representations in Vector Space](130116_Efficient_Estimation_Of_Word_Representations_In_Vector_Space.md) · 130116
- **next** [SyntaxSQLNet: Syntax Tree Networks for Complex and Cross-Domain Text-to-SQL Task](../nl2sql/181005_SyntaxSQLNet_Syntax_Tree_Networks_Complex_Cross_Domain.md) · 181005
- **next** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](../nl2sql/190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **next** [LGESQL: Line Graph Enhanced Text-to-SQL Model with Mixed Local and Non-Local Relations](../nl2sql/210601_LGESQL_Line_Graph_Enhanced_Text_to_SQL.md) · 210602
- **next** [Deep contextualized word representations](180215_Deep_Contextualized_Word_Representations.md) · 180215
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
