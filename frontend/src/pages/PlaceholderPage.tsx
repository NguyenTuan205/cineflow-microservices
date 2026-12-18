import { Card } from '../components/ui/Card';
import { Badge } from '../components/ui/Badge';

interface PlaceholderPageProps {
  title: string;
  phase: string;
  description: string;
}

export function PlaceholderPage({ title, phase, description }: PlaceholderPageProps) {
  return (
    <section className="mx-auto max-w-2xl">
      <Card padding="lg">
        <Badge variant="accent">{phase}</Badge>
        <h1 className="mt-3 text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
          {title}
        </h1>
        <p className="mt-2 text-sm text-[var(--text-secondary)]">{description}</p>
      </Card>
    </section>
  );
}
