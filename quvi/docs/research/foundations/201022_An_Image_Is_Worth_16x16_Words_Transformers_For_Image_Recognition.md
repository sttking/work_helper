# An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale

**Source** ICLR 2021 · 2020-10-22 · [original](https://arxiv.org/abs/2010.11929) · Alexey Dosovitskiy, Lucas Beyer, Alexander Kolesnikov, Dirk Weissenborn, Xiaohua Zhai, Thomas Unterthiner, Mostafa Dehghani, Matthias Minderer, Georg Heigold, Sylvain Gelly, Jakob Uszkoreit, Neil Houlsby (Google Research, Brain Team)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Even though the Transformer architecture became the de facto standard in NLP, its application in computer vision had remained at the level of combining with CNNs or replacing parts of the CNN structure. **Breaking away from the CNN-centric vision paradigm represented by [Deep Residual Learning for Image Recognition (151210)](151210_Deep_Residual_Learning_For_Image_Recognition.md)**, this paper shows that **reliance on CNNs is unnecessary** — it proposes the **Vision Transformer (ViT)**, which splits an image into a sequence of 16x16 patches and feeds them directly into a standard Transformer. After pre-training on large-scale data (JFT-300M) and transferring to small- and mid-scale benchmarks such as ImageNet, CIFAR-100, and VTAB, ViT achieves **performance on par with or better than state-of-the-art CNNs at far lower training cost**. The key finding is that ViT falls behind CNNs without sufficiently large pre-training, and that large-scale pre-training compensates for the absence of inductive bias.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **prev** [ImageNet Large Scale Visual Recognition Challenge](140901_ImageNet_Large_Scale_Visual_Recognition_Challenge.md) · 140901
- **prev** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **prev** [Layer Normalization](160721_Layer_Normalization.md) · 160721
- **prev** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **next** [Learning Transferable Visual Models From Natural Language Supervision](210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md) · 210226
