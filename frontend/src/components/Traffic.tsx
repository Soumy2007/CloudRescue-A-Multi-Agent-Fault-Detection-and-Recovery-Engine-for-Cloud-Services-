import { useCallback, useState } from 'react'
import { api, TrafficStats, TrafficHistory, TrafficResponse } from '../api'
import { usePolling } from '../usePolling'

export default function Traffic() {
  const [page, setPage] = useState(0)
  const [serviceName, setServiceName] = useState('payment-service')
  const [sending, setSending] = useState(false)
  const [requestResult, setRequestResult] = useState<TrafficResponse | null>(null)
  const [requestError, setRequestError] = useState<string | null>(null)

  const loadStats = useCallback(() => api.trafficStats(), [])
  const loadHistory = useCallback(
    () => api.trafficHistory(page, 10),
    [page]
  )

  const stats = usePolling<TrafficStats>(loadStats, 5000)
  const history = usePolling(loadHistory, 5000)

  const data = stats.data
  const records = history.data?.items ?? []
  const totalPages = history.data
    ? Math.max(1, Math.ceil(history.data.total / history.data.size))
    : 1

  const regionTotal = (data?.regionARequests ?? 0) +
    (data?.regionBRequests ?? 0)

  const regionAPercent = regionTotal > 0
    ? ((data!.regionARequests / regionTotal) * 100)
    : 0
  async function simulateTraffic() {
  setSending(true)
  setRequestError(null)
  setRequestResult(null)

  try {
    const result = await api.trafficRequest(serviceName)
    setRequestResult(result)
    await Promise.all([stats.refresh(), history.refresh()])
  } catch (error) {
    setRequestError((error as Error).message)
    await Promise.all([stats.refresh(), history.refresh()])
  } finally {
    setSending(false)
  }
}
  return (
    <section className="traffic-page">
      <div className="traffic-heading">
        <div>
          <h2>Traffic Analytics</h2>
          <p>Live request statistics and regional traffic history</p>
        </div>
        <span className="traffic-live">● Live · Refreshes every 5 seconds</span>
      </div>
        <div className="panel traffic-simulator">
        <div>
          <h3>Simulate Traffic</h3>
          <p>Send a simulated request to an active service node.</p>
        </div>

        <div className="traffic-controls">
          <select
            value={serviceName}
            onChange={(e) => {
              setServiceName(e.target.value)
              setRequestResult(null)
              setRequestError(null)
            }}
            disabled={sending}
          >
            <option value="payment-service">Payment Service</option>
            <option value="order-service">Order Service</option>
            <option value="auth-service">Auth Service</option>
          </select>

          <button
            className="btn"
            onClick={simulateTraffic}
            disabled={sending}
          >
            {sending ? 'Sending Request...' : '▶ Simulate Request'}
          </button>
        </div>

        {requestError && (
          <div className="banner bad">
            Request failed: {requestError}
          </div>
        )}

        {requestResult && (
          <div className={
            requestResult.success
              ? 'traffic-response success'
              : 'traffic-response failure'
          }>
            <h4>
              {requestResult.success
                ? 'Request Successful'
                : 'Request Failed'}
            </h4>

            <p>{requestResult.message}</p>

            <div className="traffic-response-grid">
              <div>
                <span>Service</span>
                <strong>{requestResult.serviceName}</strong>
              </div>
              <div>
                <span>Region</span>
                <strong>{requestResult.region}</strong>
              </div>
              <div>
                <span>Node ID</span>
                <strong>{requestResult.nodeId}</strong>
              </div>
              <div>
                <span>HTTP Status</span>
                <strong>{requestResult.status}</strong>
              </div>
              <div>
                <span>Latency</span>
                <strong>{requestResult.latencyMs} ms</strong>
              </div>
            </div>
          </div>
        )}
      </div>
      {stats.error && (
        <div className="banner bad">
          Statistics error: {stats.error}
        </div>
      )}

      {history.error && (
        <div className="banner bad">
          History error: {history.error}
        </div>
      )}

      <div className="traffic-kpis">
        <div className="traffic-card">
          <span>Total Requests</span>
          <strong>{data?.totalRequests ?? '—'}</strong>
        </div>

        <div className="traffic-card">
          <span>Successful Requests</span>
          <strong className="traffic-success">
            {data?.successfulRequests ?? '—'}
          </strong>
        </div>

        <div className="traffic-card">
          <span>Failed Requests</span>
          <strong className="traffic-failure">
            {data?.failedRequests ?? '—'}
          </strong>
        </div>

        <div className="traffic-card">
          <span>Success Rate</span>
          <strong>{data ? `${data.successRate.toFixed(1)}%` : '—'}</strong>
        </div>

        <div className="traffic-card">
          <span>Average Latency</span>
          <strong>
            {data ? `${data.averageLatencyMs.toFixed(1)} ms` : '—'}
          </strong>
        </div>
      </div>

      <div className="panel traffic-region">
        <h3>Regional Traffic Distribution</h3>

        <div className="traffic-region-row">
          <div className="traffic-region-label">
            <strong>Region A</strong>
            <span>{data?.regionARequests ?? 0} requests</span>
          </div>
          <div className="traffic-bar">
            <div
                className="traffic-bar-a"
                style={{ width: `${regionAPercent}%` }}
           />
          </div>
        </div>

        <div className="traffic-region-row">
          <div className="traffic-region-label">
            <strong>Region B</strong>
            <span>{data?.regionBRequests ?? 0} requests</span>
          </div>
          <div className="traffic-bar">
            <div
             className="traffic-bar-b"
             style={{ width: `${regionTotal > 0 ? 100 - regionAPercent : 0}%` }}
           />
          </div>
        </div>
      </div>

      <div className="panel traffic-history">
        <div className="traffic-table-heading">
          <div>
            <h3>Recent Traffic History</h3>
            <p>Recorded requests served by simulated regions</p>
          </div>
          <button className="btn" onClick={() => history.refresh()}>
            Refresh
          </button>
        </div>

        {history.data && records.length === 0 ? (
          <div className="empty">No traffic requests recorded yet.</div>
        ) : !history.data ? (
          <div className="empty">Loading traffic history...</div>
        ) : (
          <>
            <div className="scroll">
              <table className="tbl">
                <thead>
                  <tr>
                    <th>ID</th>
                    <th>Service</th>
                    <th>Region</th>
                    <th>Node</th>
                    <th>Latency</th>
                    <th>HTTP Status</th>
                    <th>Result</th>
                    <th>Requested At (UTC)</th>
                  </tr>
                </thead>
                <tbody>
                  {records.map((record: TrafficHistory) => (
                    <tr key={record.id}>
                      <td className="mono">{record.id}</td>
                      <td>{record.serviceName}</td>
                      <td>
                        <span className="chip">
                          Region {record.region}
                        </span>
                      </td>
                      <td>{record.nodeId}</td>
                      <td>{record.latencyMs} ms</td>
                      <td>{record.status}</td>
                      <td>
                        <span className={
                          record.success
                            ? 'traffic-result success'
                            : 'traffic-result failure'
                        }>
                          {record.success ? 'SUCCESS' : 'FAILED'}
                        </span>
                      </td>
                      <td className="mono">
                        {new Date(record.requestedAt).toLocaleString(
                          'en-GB',
                          { timeZone: 'UTC' }
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="traffic-pagination">
              <span>
                Page {page + 1} of {totalPages} · {history.data.total} records
              </span>
              <div>
                <button
                  className="btn"
                  disabled={page === 0}
                  onClick={() => setPage(p => Math.max(0, p - 1))}
                >
                  Previous
                </button>
                <button
                  className="btn"
                  disabled={page + 1 >= totalPages}
                  onClick={() => setPage(p => p + 1)}
                >
                  Next
                </button>
              </div>
            </div>
          </>
        )}
      </div>
    </section>
  )
}