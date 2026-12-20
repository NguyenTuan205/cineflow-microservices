import { useRef, type KeyboardEvent } from 'react';
import { Building2, CalendarClock, Film } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import { MoviesTab } from '../components/admin/MoviesTab';
import { Card } from '../components/ui/Card';

export type AdminTab = 'movies' | 'theaters' | 'showtimes';

const ADMIN_TABS: Array<{ id: AdminTab; label: string; Icon: typeof Film }> = [
  { id: 'movies', label: 'Movies', Icon: Film },
  { id: 'theaters', label: 'Theaters & Rooms', Icon: Building2 },
  { id: 'showtimes', label: 'Showtimes', Icon: CalendarClock },
];

function parseAdminTab(raw: string | null): AdminTab {
  if (raw === 'theaters' || raw === 'showtimes' || raw === 'movies') {
    return raw;
  }
  return 'movies';
}

export function AdminPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const activeTab = parseAdminTab(searchParams.get('tab'));
  const tabRefs = useRef<Array<HTMLButtonElement | null>>([]);

  function handleSelectTab(tab: AdminTab) {
    setSearchParams({ tab }, { replace: true });
  }

  function handleTabKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    let nextIndex: number | null = null;
    if (event.key === 'ArrowRight') {
      nextIndex = (index + 1) % ADMIN_TABS.length;
    } else if (event.key === 'ArrowLeft') {
      nextIndex = (index - 1 + ADMIN_TABS.length) % ADMIN_TABS.length;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = ADMIN_TABS.length - 1;
    }

    if (nextIndex !== null) {
      event.preventDefault();
      handleSelectTab(ADMIN_TABS[nextIndex].id);
      tabRefs.current[nextIndex]?.focus();
    }
  }

  return (
    <div className="space-y-6">
      <header className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
          Admin Console
        </h1>
        <p className="text-sm text-[var(--text-secondary)]">
          Manage Movies, Theaters, Screen Rooms, and Showtimes across CineFlow.
        </p>
      </header>

      <div
        role="tablist"
        aria-label="Admin management sections"
        className="flex gap-2 overflow-x-auto border-b border-[var(--border-subtle)]"
      >
        {ADMIN_TABS.map(({ id, label, Icon }, index) => {
          const isActive = activeTab === id;
          return (
            <button
              key={id}
              ref={(el) => {
                tabRefs.current[index] = el;
              }}
              id={`admin-tab-${id}`}
              type="button"
              role="tab"
              aria-selected={isActive}
              aria-controls={`admin-panel-${id}`}
              tabIndex={isActive ? 0 : -1}
              onClick={() => handleSelectTab(id)}
              onKeyDown={(event) => handleTabKeyDown(event, index)}
              className={`inline-flex min-h-11 shrink-0 items-center gap-2 border-b-2 px-3 text-sm font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-10 ${
                isActive
                  ? 'border-[var(--accent-primary)] text-[var(--text-primary)]'
                  : 'border-transparent text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
              }`}
            >
              <Icon className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
              <span>{label}</span>
            </button>
          );
        })}
      </div>

      <div
        role="tabpanel"
        id={`admin-panel-${activeTab}`}
        aria-labelledby={`admin-tab-${activeTab}`}
      >
        {activeTab === 'movies' && <MoviesTab />}

        {activeTab === 'theaters' && (
          <Card padding="lg" className="text-sm text-[var(--text-secondary)]">
            Theaters &amp; Screen Rooms management will be added in Ticket 03.
          </Card>
        )}

        {activeTab === 'showtimes' && (
          <Card padding="lg" className="text-sm text-[var(--text-secondary)]">
            Showtimes management will be added in Ticket 04.
          </Card>
        )}
      </div>
    </div>
  );
}
