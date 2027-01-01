# High-Resolution Image Synthesis with Latent Diffusion Models

**Source** CVPR 2022 · 2021-12-20 · [original](https://arxiv.org/abs/2112.10752) · Robin Rombach, Andreas Blattmann, Dominik Lorenz, Patrick Esser, Björn Ommer (Ludwig Maximilian University of Munich, **IWR Heidelberg University**, Runway ML)
**Difficulty** L3 · **Verdict** CORE

## Abstract

To solve the **computational cost** problem of diffusion models, proposes **Latent Diffusion Models (LDM)**, which perform the diffusion process in **latent space** rather than pixel space. After compressing the image into a low-dimensional latent space with a pretrained autoencoder, diffusion is performed in this latent space, achieving computational efficiency and generation quality at the same time. A cross-attention-based **conditioning mechanism** supports diverse conditional generation such as text, layout, and semantic maps. It beats ADM-G on class-conditional ImageNet (FID 3.60 vs 4.59) with **fewer parameters and ~4× less training compute**, and is competitive — though not uniformly best — on unconditional synthesis, where StyleGAN still leads on CelebA-HQ and ADM on LSUN-Bedrooms. This paper is the foundational technology of **Stable Diffusion** and is central to the mainstreaming of generative AI.

## Progression
- **prev** [Auto-Encoding Variational Bayes](131220_Auto_Encoding_Variational_Bayes.md) · 131220
- **prev** [Deep Unsupervised Learning using Nonequilibrium Thermodynamics](150312_Deep_Unsupervised_Learning_Using_Nonequilibrium_Thermodynamics.md) · 150312
- **prev** [Denoising Diffusion Probabilistic Models](200619_Denoising_Diffusion_Probabilistic_Models.md) · 200619
- **prev** [Learning Transferable Visual Models From Natural Language Supervision](210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md) · 210226
