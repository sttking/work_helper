# Learning Transferable Visual Models From Natural Language Supervision

**Source** ICML 2021 · 2021-02-26 · [original](https://arxiv.org/abs/2103.00020) · Alec Radford, Jong Wook Kim, Chris Hallacy, Aditya Ramesh, Gabriel Goh, Sandhini Agarwal, Girish Sastry, Amanda Askell, Pamela Mishkin, Jack Clark, Gretchen Krueger, Ilya Sutskever (OpenAI)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Existing computer vision systems are trained to predict a fixed, predefined set of object categories, and recognizing a new visual concept requires additional labeled data. **Extending the Transformer vision architecture proven by [ViT(201022)](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) to text-image contrastive learning**, this paper presents a method that learns visual representations from scratch over **400 million (image, text) pairs** collected from the internet, using **the simple contrastive pre-training task of matching images to their corresponding text captions**. After pre-training, natural language can be used to reference learned visual concepts or describe new ones, enabling **zero-shot transfer** to downstream tasks. Evaluated on **more than 30 datasets** spanning OCR, action recognition, geo-localization, fine-grained classification, and more, it performs competitively with fully supervised baselines on most tasks without dataset-specific training, and notably **matches the accuracy of the original ResNet-50 on ImageNet zero-shot**.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **prev** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **prev** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **prev** [An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) · 201022
- **next** [High-Resolution Image Synthesis with Latent Diffusion Models](211220_High_Resolution_Image_Synthesis_With_Latent_Diffusion_Models.md) · 211220
- **next** [A Path Towards Autonomous Machine Intelligence](220627_A_Path_Towards_Autonomous_Machine_Intelligence.md) · 220627
- **next** [Gemini: A Family of Highly Capable Multimodal Models](231206_Gemini_A_Family_Of_Highly_Capable_Multimodal_Models.md) · 231206
