const SHOTS = [
  ['overview', 'Overview', 'A live 3D graph of money moving between accounts. Held payments glow red and their light stops half way, because the money has not arrived.'],
  ['hood', 'Under the hood', 'Send a real payment and follow it through the API, fraud scoring, database, event stream and audit chain, with real timings.'],
  ['lab', 'Stress lab', 'Take parts of the bank down, race payments against each other, or try to rewrite the ledger.'],
  ['review', 'Review', 'Held payments with the reasons the model gave, for a person to release or reject.'],
]
const PROMISES = [
  ['A retried request pays once', 'The request key is claimed in the same transaction as the money.'],
  ['Money cannot be spent twice', 'Accounts are locked in a fixed order, and the database forbids overdrafts.'],
  ['Silence from another bank is not failure', 'The money stays reserved until there is a definite answer.'],
  ['History cannot be edited quietly', 'Records are append only and sealed in a hash chain.'],
  ['A model cannot change unnoticed', 'A new one scores in shadow, and two people must agree to switch.'],
]

export function About() {
  return (
    <article className="about">
      <h1>Keel is a payment system that keeps its books right while you try to break it.</h1>
      <p className="lede">Moving a number between two accounts is easy. The hard part is the phone that retries, two payments racing for the same money, a bank that never replies and someone editing last month’s records.</p>
      <h2>What it promises</h2>
      <dl>{PROMISES.map(([t, d]) => <div key={t}><dt>{t}</dt><dd>{d}</dd></div>)}</dl>
      <h2>What it looks like</h2>
      {SHOTS.map(([file, title, text]) => (
        <figure key={file}><img src={`/shots/${file}.png`} alt={`${title} screen`} loading="lazy" /><figcaption><b>{title}.</b> {text}</figcaption></figure>
      ))}
      <h2>How it is built</h2>
      <p>Java 25 and Spring Boot run the payments core on PostgreSQL. Events go out through Kafka. A Python service scores fraud with logistic regression and gradient boosting and explains what it holds. The console is React, TypeScript and Three.js. An MCP server lets an AI assistant investigate, with no permission to move money.</p>
      <h2>What was measured</h2>
      <p>On one laptop, about 380 payments a second with fraud scoring, and no payment lost or repeated across 10 forced server crashes. macOS does not force every database write to disk, so read the speed as indicative.</p>
      <h2>What it is not</h2>
      <p>A learning project, not a bank. One database, one currency, a simulated partner bank, synthetic fraud data and made-up people.</p>
      <p className="by">Built by Nishant Patil. <a href="https://github.com/ta1rc" target="_blank" rel="noreferrer">GitHub</a> <a href="https://www.linkedin.com/in/nishant-patil-b46244319" target="_blank" rel="noreferrer">LinkedIn</a></p>
    </article>
  )
}
