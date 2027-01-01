# Geoffrey Hinton Nobel Prize Lecture: Boltzmann Machines

**Source** Nobel Prize · 2024-12-08 · [original](https://www.nobelprize.org/prizes/physics/2024/hinton/lecture/) · Geoffrey Hinton (University of Toronto & Vector Institute)
**Difficulty** L3 · **Verdict** CORE
- **Primary sources**: lecture slide deck ["Boltzmann Machines"](https://www.nobelprize.org/uploads/2024/12/hinton-lecture-1.pdf) (27 slides, delivered 8 Dec 2024, Aula Magna, Stockholm University; introduced by Prof. Ellen Moons, Chair of the Nobel Committee for Physics) + the separate [banquet speech](https://www.nobelprize.org/prizes/physics/2024/hinton/speech/) (10 Dec 2024)

## Summary
- Hinton's Nobel lecture retells, without equations, how the Hopfield net's energy minimization became the Boltzmann machine — which constructs interpretations of input rather than storing memories.
- The wake/sleep rule made the gradient locally computable and so biologically plausible, unlike backprop's backward pass — but it was too slow to be practical.
- Restricting connections gave the RBM, whose stacking unlocked deep-network pre-training — though Hinton calls stacked RBMs an enzyme, needed only until the transition was made.

## Progression
**AF(blog)-JD cross-connection.** This is the only document that provides the origins of deep learning as a primary source (the inventor's own account). Whereas a contemporary pioneer in [Yoshua Bengio: Deep Learning (181020)](181020_yoshua_bengio_deep_learning_lex_fridman.md) diagnoses the limits of deep learning and lays out future directions (causal reasoning, disentangled representations), this lecture records the technical trajectory itself — Hopfield net → Boltzmann machine → RBM → backpropagation renaissance. Hinton later crosses with the AF(blog)-JD progression in [Geoffrey Hinton and Jeff Dean in Conversation (251204)](251204_geoffrey_hinton_jeff_dean_neurips_conversation.md), where he looks back on the practical decisions from AlexNet to the Transformer.

- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **prev** [Generative Adversarial Networks](140610_Generative_Adversarial_Networks.md) · 140610
- **prev** [Distilling the Knowledge in a Neural Network](150309_Distilling_The_Knowledge_In_A_Neural_Network.md) · 150309
- **prev** [Deep learning](150528_Deep_Learning.md) · 150528
- **prev** [Yoshua Bengio: Deep Learning](181020_yoshua_bengio_deep_learning_lex_fridman.md) · 181020
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [Learning representations by back-propagating errors](861009_Learning_Representations_By_Back_Propagating_Errors.md) · 861009
- **next** [Superintelligent Agents Pose Catastrophic Risks: Can Scientist AI Offer a Safer Path?](250221_Superintelligent_Agents_Pose_Catastrophic_Risks_Scientist_AI.md) · 250221
- **next** [Geoffrey Hinton and Jeff Dean in Conversation — Recorded Live at NeurIPS 2025](251204_geoffrey_hinton_jeff_dean_neurips_conversation.md) · 251204
- **peer** [Demis Hassabis Nobel Lecture: Protein Structure Prediction](241208_Demis_Hassabis_Nobel_Lecture_Protein_Structure_Prediction.md) · 241208
