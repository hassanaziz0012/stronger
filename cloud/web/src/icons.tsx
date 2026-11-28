// Material Symbols (rounded, weight 400), bundled so the page loads nothing from elsewhere.
import type { JSX } from 'preact';
import home from '@material-symbols/svg-400/rounded/home.svg?raw';
import homeFill from '@material-symbols/svg-400/rounded/home-fill.svg?raw';
import calendarMonth from '@material-symbols/svg-400/rounded/calendar_month.svg?raw';
import calendarMonthFill from '@material-symbols/svg-400/rounded/calendar_month-fill.svg?raw';
import fitnessCenter from '@material-symbols/svg-400/rounded/fitness_center.svg?raw';
import fitnessCenterFill from '@material-symbols/svg-400/rounded/fitness_center-fill.svg?raw';
import monitorWeight from '@material-symbols/svg-400/rounded/monitor_weight.svg?raw';
import monitorWeightFill from '@material-symbols/svg-400/rounded/monitor_weight-fill.svg?raw';
import contentPaste from '@material-symbols/svg-400/rounded/content_paste.svg?raw';
import contentPasteFill from '@material-symbols/svg-400/rounded/content_paste-fill.svg?raw';
import settings from '@material-symbols/svg-400/rounded/settings.svg?raw';
import settingsFill from '@material-symbols/svg-400/rounded/settings-fill.svg?raw';
import logout from '@material-symbols/svg-400/rounded/logout.svg?raw';
import logoutFill from '@material-symbols/svg-400/rounded/logout-fill.svg?raw';
import arrowBack from '@material-symbols/svg-400/rounded/arrow_back.svg?raw';
import arrowBackFill from '@material-symbols/svg-400/rounded/arrow_back-fill.svg?raw';
import search from '@material-symbols/svg-400/rounded/search.svg?raw';
import searchFill from '@material-symbols/svg-400/rounded/search-fill.svg?raw';
import trophy from '@material-symbols/svg-400/rounded/trophy.svg?raw';
import trophyFill from '@material-symbols/svg-400/rounded/trophy-fill.svg?raw';
import timer from '@material-symbols/svg-400/rounded/timer.svg?raw';
import timerFill from '@material-symbols/svg-400/rounded/timer-fill.svg?raw';
import close from '@material-symbols/svg-400/rounded/close.svg?raw';
import closeFill from '@material-symbols/svg-400/rounded/close-fill.svg?raw';
import chevronRight from '@material-symbols/svg-400/rounded/chevron_right.svg?raw';
import chevronRightFill from '@material-symbols/svg-400/rounded/chevron_right-fill.svg?raw';
import sync from '@material-symbols/svg-400/rounded/sync.svg?raw';
import syncFill from '@material-symbols/svg-400/rounded/sync-fill.svg?raw';
import noteStack from '@material-symbols/svg-400/rounded/note_stack.svg?raw';
import noteStackFill from '@material-symbols/svg-400/rounded/note_stack-fill.svg?raw';
import event from '@material-symbols/svg-400/rounded/event.svg?raw';
import eventFill from '@material-symbols/svg-400/rounded/event-fill.svg?raw';
import schedule from '@material-symbols/svg-400/rounded/schedule.svg?raw';
import scheduleFill from '@material-symbols/svg-400/rounded/schedule-fill.svg?raw';
import ecgHeart from '@material-symbols/svg-400/rounded/ecg_heart.svg?raw';
import ecgHeartFill from '@material-symbols/svg-400/rounded/ecg_heart-fill.svg?raw';
import directionsRun from '@material-symbols/svg-400/rounded/directions_run.svg?raw';
import directionsRunFill from '@material-symbols/svg-400/rounded/directions_run-fill.svg?raw';

const icons = {
  home: [home, homeFill], calendar: [calendarMonth, calendarMonthFill], fitness: [fitnessCenter, fitnessCenterFill],
  body: [monitorWeight, monitorWeightFill], templates: [contentPaste, contentPasteFill], settings: [settings, settingsFill],
  logout: [logout, logoutFill], back: [arrowBack, arrowBackFill], search: [search, searchFill], trophy: [trophy, trophyFill],
  timer: [timer, timerFill], close: [close, closeFill], chevron: [chevronRight, chevronRightFill], sync: [sync, syncFill],
  notes: [noteStack, noteStackFill], event: [event, eventFill], schedule: [schedule, scheduleFill],
  health: [ecgHeart, ecgHeartFill], run: [directionsRun, directionsRunFill],
} as const;

export type IconName = keyof typeof icons;

const inner = (svg: string) => svg.replace(/^<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '');

export function Icon({ name, filled = false, size = 24, class: cls = '' }: { name: IconName; filled?: boolean; size?: number; class?: string }): JSX.Element {
  return (
    <svg class={`icon ${cls}`} width={size} height={size} viewBox="0 -960 960 960" fill="currentColor" aria-hidden="true"
      dangerouslySetInnerHTML={{ __html: inner(icons[name][filled ? 1 : 0]) }} />
  );
}
