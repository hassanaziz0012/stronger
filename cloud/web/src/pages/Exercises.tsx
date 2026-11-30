import { useState } from 'preact/hooks';
import type { Exercise } from '../api';
import { BODY_PARTS, EQUIPMENT, plural, relativeDay } from '../format';
import { Icon } from '../icons';
import { Async, ButtonGroup, Link, TopBar, useLoad } from '../ui';

type Usage = { exercise_id: number; workouts: number; sets: number; last_at: number };
type Sort = 'name' | 'often' | 'recent';

// Remembered for the session so Back returns to the same view.
const view = { q: '', part: '', doneOnly: true, sort: 'recent' as Sort };

export function Exercises() {
  const l = useLoad<{ exercises: Exercise[]; usage: Usage[] }>('/exercises');
  const [q, setQ] = useState(view.q);
  const [part, setPart] = useState(view.part);
  const [doneOnly, setDoneOnly] = useState(view.doneOnly);
  const [sort, setSort] = useState<Sort>(view.sort);
  Object.assign(view, { q, part, doneOnly, sort });

  return (
    <>
      <TopBar title="Exercises" />
      <label class="field" style="margin-bottom:16px">
        <Icon name="search" />
        <input type="search" placeholder="Search exercises" value={q} onInput={(e) => setQ((e.target as HTMLInputElement).value)} />
        {q && <button class="icon-btn" aria-label="Clear" onClick={() => setQ('')}><Icon name="close" /></button>}
      </label>
      <div class="chips">
        <button class={`chip ${doneOnly ? 'on' : ''}`} onClick={() => setDoneOnly(!doneOnly)}>Done before</button>
        {Object.entries(BODY_PARTS).map(([k, label]) => (
          <button key={k} class={`chip ${part === k ? 'on' : ''}`} onClick={() => setPart(part === k ? '' : k)}>{label}</button>
        ))}
      </div>
      <div class="row between wrap" style="margin-bottom:16px">
        <ButtonGroup small value={sort} onChange={setSort} options={[['recent', 'Recent'], ['often', 'Most done'], ['name', 'A–Z']]} />
      </div>
      <Async l={l}>
        {(d) => {
          const usage = new Map(d.usage.map((u) => [u.exercise_id, u]));
          const words = q.toLowerCase().split(/\s+/).filter(Boolean);
          let list = d.exercises.filter((e) =>
            (!doneOnly || usage.has(e.id)) && (!part || e.body_part === part) && (usage.has(e.id) || !e.is_archived) &&
            words.every((w) => e.name.toLowerCase().includes(w)));
          if (sort === 'often') list = [...list].sort((a, b) => (usage.get(b.id)?.workouts ?? 0) - (usage.get(a.id)?.workouts ?? 0));
          if (sort === 'recent') list = [...list].sort((a, b) => (usage.get(b.id)?.last_at ?? 0) - (usage.get(a.id)?.last_at ?? 0));
          if (!list.length) return <div class="empty body-l">No exercises match.</div>;
          return (
            <div class="exercise-grid">
              {list.map((e) => {
                const u = usage.get(e.id);
                return (
                  <Link key={e.id} href={`/exercises/${e.id}`}>
                    <span class="lead">{e.name[0]}</span>
                    <div class="grow">
                      <div class="title-s">{e.name}</div>
                      <div class="body-m muted">{BODY_PARTS[e.body_part] ?? e.body_part} · {EQUIPMENT[e.equipment] ?? e.equipment}{e.is_custom ? ' · Custom' : ''}</div>
                    </div>
                    {u && (
                      <div class="body-s muted" style="text-align:right">
                        <div>{plural(u.workouts, 'workout')}</div>
                        <div>{relativeDay(u.last_at)}</div>
                      </div>
                    )}
                    <Icon name="chevron" class="muted" />
                  </Link>
                );
              })}
            </div>
          );
        }}
      </Async>
    </>
  );
}
