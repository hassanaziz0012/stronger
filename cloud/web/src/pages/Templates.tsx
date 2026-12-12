import { Fragment } from 'preact';
import type { Template, TemplateExercise } from '../api';
import { relativeDay, SET_SHORT } from '../format';
import { Async, Link, TopBar, useApp, useLoad } from '../ui';

function parse(t: Template): TemplateExercise[] {
  try { return JSON.parse(t.exercises) as TemplateExercise[]; } catch { return []; }
}

export function Templates() {
  const { exercises } = useApp();
  const l = useLoad<{ templates: Template[] }>('/templates');
  return (
    <>
      <TopBar title="Templates" />
      <Async l={l}>
        {({ templates }) => templates.length === 0 ? <div class="empty body-l">No templates synced yet.</div> : (
          <div class="grid two">
            {templates.map((t) => {
              const list = parse(t);
              return (
                <div class="card" key={t.id}>
                  <div class="row between" style="align-items:flex-start">
                    <div class="title-m">{t.name}</div>
                    <span class="body-s muted">{t.last_used_at ? `Used ${relativeDay(t.last_used_at).toLowerCase()}` : 'Never used'}</span>
                  </div>
                  {t.notes && <p class="body-m muted" style="margin:4px 0 0;white-space:pre-wrap">{t.notes}</p>}
                  <table class="sets body-m" style="margin-top:12px">
                    <tbody>
                      {list.map((x, i) => {
                        const e = exercises.get(x.exerciseId);
                        const warm = (x.sets ?? []).filter((s) => s.type === 'WARMUP').length;
                        const work = (x.sets ?? []).length - warm;
                        // A section's name heads its first exercise.
                        const section = x.sectionKey != null && x.sectionKey !== list[i - 1]?.sectionKey ? (x.sectionName || 'Section') : null;
                        return (
                          <Fragment key={i}>
                          {section && (
                            <tr>
                              <td colSpan={2} class="title-s" style="padding-top:12px;color:var(--md-sys-color-primary)">{section}</td>
                            </tr>
                          )}
                          <tr>
                            <td>
                              {e ? <Link href={`/exercises/${e.id}`}>{e.name}</Link> : 'Unknown exercise'}
                              {x.supersetId != null && <span class="muted"> · superset</span>}
                            </td>
                            <td class="r muted num">
                              {work} {work === 1 ? 'set' : 'sets'}{warm ? ` + ${warm}${SET_SHORT.WARMUP}` : ''}
                            </td>
                          </tr>
                          </Fragment>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              );
            })}
          </div>
        )}
      </Async>
    </>
  );
}
