import type { components } from '../../services/generated/api';
import { emptyRatio } from './SemanticRatioFields';

type S = components['schemas'];
export type QuestionDraft =
  | { mode: 'metric'; question: string; dimension: string }
  | { mode: 'ratio'; question: string; ratio: typeof emptyRatio }
  | { mode: 'agent'; question: string; previous?: S['SemanticSelection'] };

export function newQuestion(mode: QuestionDraft['mode'] = 'metric'): QuestionDraft {
  switch (mode) {
    case 'ratio':
      return { mode, question: '', ratio: emptyRatio };
    case 'agent':
      return { mode, question: '' };
    case 'metric':
      return { mode, question: '', dimension: '' };
  }
}
