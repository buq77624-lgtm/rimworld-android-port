using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;
using SteamKit2;
using SteamKit2.Authentication;
using SteamKit2.CDN;
using SteamKit2.Discovery;
using SteamKit2.Internal;

namespace PortWorkshop
{
	internal enum SessionState
	{
		Off,
		Connecting,
		SignedOut,       // connected, nobody signed in: the QR code and the password form are offered
		Authenticating,  // a password is being checked
		NeedCode,        // Steam Guard wants a code (CodePrompt says which)
		WaitingApproval, // Steam Guard waits for the sign-in to be approved in the Steam app
		LoggingOn,
		Online,
	}

	/// <summary>
	/// The connection to Steam (SteamKit2), on a thread of its own that runs SteamKit2's callbacks. Signing in is done
	/// with Steam's own authentication: a QR code that the Steam app approves, or the account name and password, which
	/// are used for this one sign-in and not kept. What is kept (in the app's private files, which no other app can
	/// read) is the refresh token Steam hands out for a remembered sign-in, so that later sessions sign in by themselves;
	/// signing out deletes it.
	/// </summary>
	internal static class Session
	{
		public const uint App = 294100;

		private static SteamClient client;
		private static CallbackManager manager;
		private static SteamUser user;
		private static SteamApps apps;
		private static SteamContent content;
		private static PublishedFile publishedFiles;
		private static Client cdn;
		private static Thread pump;
		private static volatile bool wanted, connected;
		// The update check's use of the connection (Updates, at the main menu, with or without the window): it signs in
		// with the remembered token or not at all (no QR code; a token Steam does not take stays, for the window to try),
		// and gives the connection up when it is done (EndCheck), unless the window uses it.
		private static volatile bool checking;
		// Why the update check's sign-in did not come, for its line in the log.
		private static volatile string refusal;
		// Set when this side ends the connection (Stop, EndCheck): a window opened again before the end has come finds
		// the connection still up and makes no new one, so it is made once the end has come (OnDisconnected).
		private static volatile bool endAsked;
		// The window (on the game's thread) and the update check (on a worker) may both be the first to connect.
		private static readonly object starting = new object();
		private static CancellationTokenSource authCancel;
		private static TaskCompletionSource<string> codeSource;
		private static long authOpSeq;
		private static volatile bool passwordAuthActive;
		private static volatile string pendingAuthAccount;
		private static volatile string pendingAuthPassword;
		private static uint cellId;

		private static void ClearPendingAuth()
		{
			pendingAuthAccount = null;
			pendingAuthPassword = null;
		}
		private static byte[] depotKey;
		private static List<Server> servers;

		public static volatile SessionState State = SessionState.Off;
		public static volatile string Message = "";
		public static volatile string Account = "";
		public static volatile string CodePrompt = "";
		public static volatile string QrUrl = "";

		// Network optimization settings & live connection telemetry
		public static volatile string NetMode = "auto"; // "off" (no acceleration: Steam's own servers, TCP) | "auto" | "ws" | "all"
		public static volatile uint PreferredCellId = 0; // 0 = auto, 132 = Shanghai, 47 = HK, 45 = Singapore, 35 = Tokyo
		public static volatile string ActiveProxyUrl = "";
		public static volatile int ChunkConcurrency = 8;
		public static volatile string ConnectPhase = "";
		public static volatile string ConnectedHost = "";
		public static volatile int ConnectedPingMs = -1;
		public static volatile string ActiveCdnHost = "";

		private static int wsConsecutiveFailures;
		private static int connectingInProgress;
		private static long connectAttemptSeq;
		private static volatile bool switchRequested;
		private static readonly HashSet<string> badCmEndpoints = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

		private static readonly (string host, int port)[] SeedWsServers = new[]
		{
			("ext1-hkg1.steamserver.net", 443),
			("ext2-hkg1.steamserver.net", 443),
			("ext1-sgp1.steamserver.net", 443),
			("ext2-sgp1.steamserver.net", 443),
			("ext1-tyo1.steamserver.net", 443),
			("ext1-sha1.steamserver.net", 443),
			("ext1-pek1.steamserver.net", 443),
			("ext1-can1.steamserver.net", 443),
			("cmp1-iad1.steamserver.net", 443),
			("cmp2-iad1.steamserver.net", 443),
		};

		internal static string PrivateDir
		{
			get
			{
				// Strip ":processSuffix" (e.g. ":workshop") so the launcher service shares files/steam/ with the main app.
				string raw = File.ReadAllText("/proc/self/cmdline").Split('\0')[0].Trim();
				int colon = raw.IndexOf(':');
				string package = colon > 0 ? raw.Substring(0, colon) : raw;
				string dir = Path.Combine("/data/data", package, "files", "steam");
				Directory.CreateDirectory(dir);
				return dir;
			}
		}

		private static string LoginFile => Path.Combine(PrivateDir, "login");

		private static void Log(string text)
		{
			Console.WriteLine("[workshop] " + text);
		}

		/// <summary>An identity for this installation, made once: what Steam sees as this machine.</summary>
		private sealed class Machine : IMachineInfoProvider
		{
			private readonly byte[] guid;

			public Machine()
			{
				string file = Path.Combine(PrivateDir, "machine");
				if (File.Exists(file) && new FileInfo(file).Length == 16)
				{
					guid = File.ReadAllBytes(file);
				}
				else
				{
					guid = RandomNumberGenerator.GetBytes(16);
					File.WriteAllBytes(file, guid);
				}
			}

			public uint LoginId => BitConverter.ToUInt32(guid, 0);
			public byte[] GetMachineGuid() => guid;
			public byte[] GetMacAddress() => guid.Take(6).ToArray();
			public byte[] GetDiskId() => guid.Reverse().ToArray();
		}

		private static Machine machine;

		// SteamKit2 knows Android as nothing at all (EOSType.Unknown); some of Steam's servers then refuse the sign-in with
		// TryAnotherCM. The phone's kernel is a Linux 6.
		private const EOSType OsType = EOSType.Linux6x;

		// A sign-in Steam asked to try on another of its servers: the remembered token is good, the server is not.
		private static volatile bool logOnElsewhere;
		private static int logOnAttempts;
		private static readonly object serversLock = new object();

		private static string BestCmFile => Path.Combine(PrivateDir, "best_cm.txt");

		private sealed class HybridServerListProvider : IServerListProvider
		{
			private readonly FileStorageServerListProvider inner;

			public HybridServerListProvider(string path)
			{
				inner = new FileStorageServerListProvider(path);
			}

			public DateTime LastServerListRefresh => inner.LastServerListRefresh;

			public async Task<IEnumerable<ServerRecord>> FetchServerListAsync()
			{
				var result = new List<ServerRecord>();
				var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
				try
				{
					IEnumerable<ServerRecord> stored = await inner.FetchServerListAsync();
					if (stored != null)
					{
						foreach (ServerRecord r in stored)
						{
							if (r == null) continue;
							string key = RecordKey(r);
							if (seen.Add(key)) result.Add(r);
						}
					}
				}
				catch (Exception e)
				{
					Log("cached CM list read failed: " + e.Message);
				}

				foreach (var seed in SeedWsServers)
				{
					string key = seed.host + ":" + seed.port + ":WS";
					if (seen.Add(key))
					{
						result.Add(ServerRecord.CreateWebSocketServer(seed.host + ":" + seed.port));
					}
				}
				return result;
			}

			public Task UpdateServerListAsync(IEnumerable<ServerRecord> endpoints)
			{
				return inner.UpdateServerListAsync(endpoints);
			}
		}

		private static string RecordKey(ServerRecord r)
		{
			if (r == null) return "";
			var (h, p) = ExtractHostPort(r.EndPoint);
			return h + ":" + p + ":" + r.ProtocolTypes;
		}

		private static (string host, int port) ExtractHostPort(EndPoint ep)
		{
			if (ep is DnsEndPoint d) return (d.Host ?? "", d.Port);
			if (ep is IPEndPoint ip) return (ip.Address.ToString(), ip.Port);
			return ("", 0);
		}

		private static bool TryParseProxyEndpoint(string raw, out string normalizedUri, out string host, out int port)
		{
			normalizedUri = "";
			host = "";
			port = 0;
			if (string.IsNullOrWhiteSpace(raw)) return false;
			string s = raw.Trim();
			if (!s.Contains("://")) s = "http://" + s;
			if (!Uri.TryCreate(s, UriKind.Absolute, out Uri u) || string.IsNullOrEmpty(u.Host) || u.Port <= 0)
			{
				return false;
			}
			normalizedUri = u.ToString();
			host = u.Host;
			port = u.Port;
			return true;
		}

		private static IWebProxy BuildWebProxy(string proxyUrl)
		{
			if (!TryParseProxyEndpoint(proxyUrl, out string normalized, out _, out _)) return null;
			return new WebProxy(normalized);
		}

		private static HttpClient CreateHttpClient(HttpClientPurpose purpose)
		{
			var handler = new SocketsHttpHandler
			{
				ConnectTimeout = TimeSpan.FromSeconds(6),
				PooledConnectionLifetime = TimeSpan.FromMinutes(3),
				PooledConnectionIdleTimeout = TimeSpan.FromMinutes(1),
				MaxConnectionsPerServer = 12,
				AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
			};
			IWebProxy proxy = BuildWebProxy(ActiveProxyUrl);
			if (proxy != null)
			{
				handler.UseProxy = true;
				handler.Proxy = proxy;
			}
			else
			{
				handler.UseProxy = false;
			}
			var http = new HttpClient(handler, disposeHandler: true);
			string purposeName = purpose.ToString();
			bool shortTimeout = purposeName.IndexOf("CM", StringComparison.OrdinalIgnoreCase) >= 0
				|| purposeName.IndexOf("WebAPI", StringComparison.OrdinalIgnoreCase) >= 0;
			http.Timeout = TimeSpan.FromSeconds(shortTimeout ? 8 : 25);
			return http;
		}

		private static ProtocolTypes DesiredProtocols()
		{
			string m = NetMode ?? "auto";
			if ("off".Equals(m, StringComparison.OrdinalIgnoreCase)) return ProtocolTypes.Tcp;
			if ("ws".Equals(m, StringComparison.OrdinalIgnoreCase)) return ProtocolTypes.WebSocket;
			if ("all".Equals(m, StringComparison.OrdinalIgnoreCase)) return ProtocolTypes.WebSocket | ProtocolTypes.Tcp;
			return wsConsecutiveFailures >= 2 ? (ProtocolTypes.WebSocket | ProtocolTypes.Tcp) : ProtocolTypes.WebSocket;
		}

		private static SteamConfiguration BuildConfiguration()
		{
			var provider = new HybridServerListProvider(Path.Combine(PrivateDir, "servers"));
			return SteamConfiguration.Create(b =>
			{
				b.WithMachineInfoProvider(machine)
				 .WithConnectionTimeout(TimeSpan.FromSeconds(6))
				 .WithProtocolTypes(DesiredProtocols())
				 .WithServerListProvider(provider)
				 .WithHttpClientFactory(CreateHttpClient);
				if (PreferredCellId > 0) b.WithCellID(PreferredCellId);
			});
		}

		public static void ApplyNetworkConfig(string netMode, uint cellIdVal, string proxyUrl, int concurrency, bool reconnect)
		{
			string cleanMode = string.IsNullOrWhiteSpace(netMode) ? "auto" : netMode.Trim().ToLowerInvariant();
			if (cleanMode != "auto" && cleanMode != "ws" && cleanMode != "all" && cleanMode != "off") cleanMode = "auto";
			string cleanProxy = (proxyUrl ?? "").Trim();
			int cleanConc = Math.Max(2, Math.Min(12, concurrency <= 0 ? 8 : concurrency));

			bool needClientRebuild = (cleanMode != NetMode)
				|| (cellIdVal != PreferredCellId)
				|| (!string.Equals(cleanProxy, ActiveProxyUrl, StringComparison.Ordinal));

			NetMode = cleanMode;
			PreferredCellId = cellIdVal;
			ActiveProxyUrl = cleanProxy;
			ChunkConcurrency = cleanConc;

			try
			{
				IWebProxy p = BuildWebProxy(cleanProxy);
				HttpClient.DefaultProxy = p ?? new WebProxy();
			}
			catch (Exception)
			{
			}

			lock (serversLock) { servers = null; }
			Log("net config: mode=" + NetMode + ", cell=" + PreferredCellId + ", proxy=" + (string.IsNullOrEmpty(ActiveProxyUrl) ? "direct" : ActiveProxyUrl) + ", conc=" + ChunkConcurrency);

			if (reconnect && needClientRebuild)
			{
				RebuildAndReconnect();
			}
			else if (reconnect)
			{
				SwitchNodeAndReconnect();
			}
		}

		private static void RebuildAndReconnect()
		{
			SteamClient old = null;
			lock (starting)
			{
				old = client;
				client = null;
				connected = false;
				ConnectedHost = "";
				ConnectedPingMs = -1;
				ActiveCdnHost = "";
			}
			if (old != null)
			{
				try
				{
					endAsked = true;
					old.Disconnect();
				}
				catch (Exception) { }
			}
			if (wanted)
			{
				Connect();
			}
		}

		/// <summary>Connects (and signs in with the remembered token, if there is one). Idempotent.</summary>
		public static void Start()
		{
			wanted = true;
			Connect();
			// Connected by the update check, which found no sign-in to use and asks for none: the window offers one.
			if (connected && State == SessionState.SignedOut && authCancel == null)
			{
				StartQr();
			}
		}

		private static void EnsureClientLocked()
		{
			if (client != null) return;
			if (File.Exists(Path.Combine(AppContext.BaseDirectory, "workshop-debug.txt")))
			{
				DebugLog.AddListener((category, message) => Console.WriteLine("[steamkit] " + category + ": " + message));
				DebugLog.Enabled = true;
			}
			machine = machine ?? new Machine();
			SteamConfiguration configuration = BuildConfiguration();
			SteamClient created = new SteamClient(configuration);
			client = created;
			manager = new CallbackManager(created);
			user = created.GetHandler<SteamUser>();
			apps = created.GetHandler<SteamApps>();
			content = created.GetHandler<SteamContent>();
			publishedFiles = created.GetHandler<SteamUnifiedMessages>().CreateService<PublishedFile>();
			cdn = new Client(created);
			manager.Subscribe<SteamClient.ConnectedCallback>(OnConnected);
			manager.Subscribe<SteamClient.DisconnectedCallback>(OnDisconnected);
			manager.Subscribe<SteamUser.LoggedOnCallback>(OnLoggedOn);
			manager.Subscribe<SteamUser.LoggedOffCallback>(OnLoggedOff);
			pump = new Thread(() =>
			{
				while (ReferenceEquals(client, created))
				{
					try
					{
						manager.RunWaitCallbacks(TimeSpan.FromMilliseconds(200));
					}
					catch (Exception e)
					{
						Log("callback failed: " + e);
					}
				}
			}) { IsBackground = true, Name = "SteamKit2" };
			pump.Start();
		}

		private static void Connect()
		{
			lock (starting)
			{
				EnsureClientLocked();
				if (!connected && State != SessionState.Connecting)
				{
					State = SessionState.Connecting;
					Message = "";
					StartFastConnect();
				}
			}
		}

		private static void SaveBestCm(EndPoint ep, int rttMs)
		{
			try
			{
				var (h, p) = ExtractHostPort(ep);
				if (string.IsNullOrEmpty(h) || p <= 0) return;
				File.WriteAllText(BestCmFile, h + "|" + p + "|" + rttMs);
			}
			catch (Exception) { }
		}

		private static ServerRecord TryLoadBestCm()
		{
			try
			{
				if (!File.Exists(BestCmFile)) return null;
				string[] parts = File.ReadAllText(BestCmFile).Trim().Split('|');
				if (parts.Length >= 2 && !string.IsNullOrWhiteSpace(parts[0]) && int.TryParse(parts[1], out int port) && port > 0)
				{
					string addr = parts[0].Trim() + ":" + port;
					lock (badCmEndpoints)
					{
						if (badCmEndpoints.Contains(parts[0].Trim() + ":" + port)) return null;
					}
					return port == 443 ? ServerRecord.CreateWebSocketServer(addr) : ServerRecord.CreateDnsSocketServer(addr);
				}
			}
			catch (Exception) { }
			return null;
		}

		private static void ClearBestCm()
		{
			try { if (File.Exists(BestCmFile)) File.Delete(BestCmFile); }
			catch (Exception) { }
		}

		private static async Task<int> ProbeTcpRttAsync(string host, int port, int timeoutMs)
		{
			if (string.IsNullOrWhiteSpace(host) || port <= 0) return int.MaxValue;
			var sw = Stopwatch.StartNew();
			using var cts = new CancellationTokenSource(timeoutMs);
			using var tcp = new TcpClient();
			try
			{
				await tcp.ConnectAsync(host, port, cts.Token).ConfigureAwait(false);
				sw.Stop();
				return Math.Max(1, (int)sw.ElapsedMilliseconds);
			}
			catch
			{
				return int.MaxValue;
			}
		}

		private static void StartFastConnect()
		{
			if (Interlocked.CompareExchange(ref connectingInProgress, 1, 0) != 0)
			{
				return;
			}
			long myAttempt = Interlocked.Increment(ref connectAttemptSeq);
			SteamClient targetClient = client;
			Task.Run(async () =>
			{
				try
				{
					if (targetClient == null || !ReferenceEquals(client, targetClient)) return;
					if (connected || (!wanted && !checking)) return;

					if (TryParseProxyEndpoint(ActiveProxyUrl, out _, out string proxyHost, out int proxyPort))
					{
						ConnectPhase = "检查代理 (" + proxyHost + ":" + proxyPort + ")…";
						int pMs = await ProbeTcpRttAsync(proxyHost, proxyPort, 1600).ConfigureAwait(false);
						if (targetClient == null || !ReferenceEquals(client, targetClient) || connected) return;
						if (pMs == int.MaxValue)
						{
							ConnectPhase = "代理端口未响应：" + proxyHost + ":" + proxyPort;
							Message = "无法连接代理 " + proxyHost + ":" + proxyPort + "，请确认代理已开启且允许局域网/本机访问。";
						}
						else
						{
							ConnectedHost = "代理 " + proxyHost + ":" + proxyPort;
							ConnectedPingMs = pMs;
							ConnectPhase = "通过代理握手 Steam (" + pMs + "ms)…";
						}
						ArmConnectWatchdog(targetClient, myAttempt);
						targetClient.Connect();
						return;
					}

					// No acceleration: let SteamKit use Steam's own server list, no candidate racing, no nodes.
					if ("off".Equals(NetMode, StringComparison.OrdinalIgnoreCase))
					{
						ConnectPhase = "直连 Steam（未启用加速）…";
						ArmConnectWatchdog(targetClient, myAttempt);
						targetClient.Connect();
						return;
					}

					// Direct path: race up to 12 WebSocket-443 (plus TCP fallback after failures) candidates in parallel
					var candidates = new List<(ServerRecord rec, string host, int port, bool isWs)>();
					var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

					void AddCandidate(ServerRecord rec)
					{
						if (rec == null || candidates.Count >= 12) return;
						var (h, p) = ExtractHostPort(rec.EndPoint);
						if (string.IsNullOrEmpty(h) || p <= 0) return;
						string hp = h + ":" + p;
						lock (badCmEndpoints)
						{
							if (badCmEndpoints.Contains(hp)) return;
						}
						bool ws = (rec.ProtocolTypes & ProtocolTypes.WebSocket) != 0;
						if ("ws".Equals(NetMode, StringComparison.OrdinalIgnoreCase) && !ws) return;
						if (wsConsecutiveFailures < 2 && !"all".Equals(NetMode, StringComparison.OrdinalIgnoreCase) && !ws) return;
						if (seen.Add(hp + ":" + (ws ? "W" : "T")))
						{
							candidates.Add((rec, h, p, ws));
						}
					}

					AddCandidate(TryLoadBestCm());
					try
					{
						foreach (ServerRecord r in targetClient.Servers.GetAllEndPoints())
						{
							if ((r.ProtocolTypes & ProtocolTypes.WebSocket) != 0) AddCandidate(r);
						}
					}
					catch (Exception) { }

					foreach (var seed in SeedWsServers)
					{
						AddCandidate(ServerRecord.CreateWebSocketServer(seed.host + ":" + seed.port));
					}

					if (wsConsecutiveFailures >= 2 || "all".Equals(NetMode, StringComparison.OrdinalIgnoreCase))
					{
						try
						{
							foreach (ServerRecord r in targetClient.Servers.GetAllEndPoints())
							{
								AddCandidate(r);
							}
						}
						catch (Exception) { }
					}

					if (candidates.Count == 0)
					{
						lock (badCmEndpoints) { badCmEndpoints.Clear(); }
						foreach (var seed in SeedWsServers)
						{
							AddCandidate(ServerRecord.CreateWebSocketServer(seed.host + ":" + seed.port));
						}
					}

					ConnectPhase = "正在并行测速 " + candidates.Count + " 个 Steam 节点…";
					var probeTasks = candidates.Select(async c =>
					{
						int ms = await ProbeTcpRttAsync(c.host, c.port, 2400).ConfigureAwait(false);
						return (c, ms);
					}).ToList();

					var results = await Task.WhenAll(probeTasks).ConfigureAwait(false);
					if (targetClient == null || !ReferenceEquals(client, targetClient) || connected || (!wanted && !checking))
					{
						return;
					}

					var best = results.Where(x => x.ms < int.MaxValue)
						.OrderBy(x => x.c.isWs ? 0 : 1)
						.ThenBy(x => x.ms)
						.FirstOrDefault();

					if (best.ms > 0 && best.ms < int.MaxValue && best.c.rec != null)
					{
						ConnectedHost = best.c.host + ":" + best.c.port;
						ConnectedPingMs = best.ms;
						ConnectPhase = "已选最快节点 " + best.c.host + " (" + best.ms + "ms)，握手中…";
						Log("fast-connect picked " + ConnectedHost + " (" + best.ms + "ms)");
						ArmConnectWatchdog(targetClient, myAttempt);
						targetClient.Connect(best.c.rec);
					}
					else
					{
						wsConsecutiveFailures++;
						ConnectedHost = "";
						ConnectedPingMs = -1;
						ConnectPhase = "节点测速超时，尝试默认连接…";
						Log("fast-connect all probes timed out, falling back to default Connect()");
						ArmConnectWatchdog(targetClient, myAttempt);
						targetClient.Connect();
					}
				}
				catch (Exception e)
				{
					Log("fast-connect failed: " + e.Message);
					try { targetClient?.Connect(); } catch (Exception) { }
				}
				finally
				{
					Interlocked.Exchange(ref connectingInProgress, 0);
				}
			});
		}

		private static void ArmConnectWatchdog(SteamClient targetClient, long attemptSeq)
		{
			Task.Delay(12000).ContinueWith(_ =>
			{
				if (ReferenceEquals(client, targetClient) && !connected && State == SessionState.Connecting
					&& Interlocked.Read(ref connectAttemptSeq) == attemptSeq && (wanted || checking))
				{
					Log("connect watchdog 12s timeout on " + ConnectedHost + " -> rotating node");
					if (!string.IsNullOrEmpty(ConnectedHost))
					{
						lock (badCmEndpoints) { badCmEndpoints.Add(ConnectedHost); }
					}
					ClearBestCm();
					wsConsecutiveFailures++;
					ConnectPhase = "节点握手超时，自动切换备用节点…";
					try
					{
						endAsked = true;
						targetClient.Disconnect();
					}
					catch (Exception) { }
				}
			});
		}

		public static void SwitchNodeAndReconnect()
		{
			if ("off".Equals(NetMode, StringComparison.OrdinalIgnoreCase))
			{
				// Acceleration is off: there is no selected node; just reconnect through Steam's own servers.
				Log("reconnect requested; acceleration is off, no node to switch");
				RebuildAndReconnect();
				return;
			}
			Log("user requested node switch");
			if (!string.IsNullOrEmpty(ConnectedHost))
			{
				lock (badCmEndpoints) { badCmEndpoints.Add(ConnectedHost); }
			}
			MarkCurrentServerBad();
			ClearBestCm();
			lock (serversLock) { servers = null; }
			switchRequested = true;
			ConnectedHost = "";
			ConnectedPingMs = -1;
			ConnectPhase = "正在切换备用 Steam 节点…";
			Message = "";
			if (client != null && (connected || State == SessionState.Connecting))
			{
				try
				{
					endAsked = true;
					client.Disconnect();
				}
				catch (Exception) { }
			}
			else if (wanted)
			{
				switchRequested = false;
				Connect();
			}
		}

		/// <summary>Disconnects (the remembered sign-in stays), unless the update check still uses the connection.</summary>
		public static void Stop()
		{
			wanted = false;
			Interlocked.Increment(ref authOpSeq);
			passwordAuthActive = false;
			ClearPendingAuth();
			CancelAuth();
			if (client != null && connected && !checking)
			{
				Disconnect();
			}
		}

		private static void Disconnect()
		{
			endAsked = true;
			client?.Disconnect();
		}

		private static void OnConnected(SteamClient.ConnectedCallback callback)
		{
			connected = true;
			switchRequested = false;
			wsConsecutiveFailures = 0;
			Message = "";
			if (client?.CurrentEndPoint != null)
			{
				var (h, p) = ExtractHostPort(client.CurrentEndPoint);
				if (!string.IsNullOrEmpty(h))
				{
					ConnectedHost = h + ":" + p;
					SaveBestCm(client.CurrentEndPoint, ConnectedPingMs);
				}
			}
			ConnectPhase = "已连接 " + ConnectedHost + "，验证登录中…";
			Log("connected to " + ConnectedHost);
			if (!wanted && !checking)
			{
				// The window was closed while the connection was being made, or the update check stopped waiting for it.
				Disconnect();
				return;
			}
			if (TryReadLogin(out string account, out string token))
			{
				LogOn(account, token);
			}
			else if (passwordAuthActive && State == SessionState.Authenticating)
			{
				ConnectPhase = "已连上 " + ConnectedHost + "，正在验证账号密码…";
			}
			else
			{
				State = SessionState.SignedOut;
				ConnectPhase = "已连上 Steam，等待扫码或账密登录";
				if (wanted)
				{
					StartQr();
				}
			}
		}

		private static void OnDisconnected(SteamClient.DisconnectedCallback callback)
		{
			connected = false;
			bool asked = endAsked;
			endAsked = false;
			bool forceSwitch = switchRequested;
			switchRequested = false;
			CancelAuth();
			Log("disconnected" + (callback.UserInitiated ? " (asked for)" : ""));
			if ((wanted || checking) && (logOnElsewhere || forceSwitch))
			{
				logOnElsewhere = false;
				State = SessionState.Connecting;
				Task.Delay(350).ContinueWith(_ => ConnectAgain());
			}
			else if (wanted && !callback.UserInitiated)
			{
				wsConsecutiveFailures++;
				State = SessionState.Connecting;
				ConnectPhase = "连接中断，正在优选备用节点重连…";
				Message = Texts.Say("和 Steam 的连接断了，正在换节点重连……", "The connection to Steam was lost, reconnecting...");
				Task.Delay(1500).ContinueWith(_ => ConnectAgain());
			}
			else if (wanted && asked)
			{
				State = SessionState.Connecting;
				Message = "";
				StartFastConnect();
			}
			else
			{
				ConnectPhase = "";
				State = SessionState.Off;
			}
		}

		private static void ConnectAgain()
		{
			lock (starting)
			{
				if (connected || client == null)
				{
					if (client == null && (wanted || checking)) Connect();
					return;
				}
				if (wanted || checking)
				{
					StartFastConnect();
				}
				else
				{
					State = SessionState.Off;
				}
			}
		}

		private static void OnLoggedOn(SteamUser.LoggedOnCallback callback)
		{
			if (callback.Result == EResult.OK)
			{
				logOnAttempts = 0;
				wsConsecutiveFailures = 0;
				cellId = PreferredCellId > 0 ? PreferredCellId : callback.CellID;
				State = SessionState.Online;
				Message = "";
				if (client?.CurrentEndPoint != null) SaveBestCm(client.CurrentEndPoint, ConnectedPingMs);
				ConnectPhase = "在线 · " + ConnectedHost + (ConnectedPingMs > 0 ? (" (" + ConnectedPingMs + "ms)") : "") + " · 区域 " + cellId;
				Log("signed in (account " + client.SteamID.AccountID + ", cell " + cellId + ")");
				return;
			}
			Log("sign-in refused: " + callback.Result + " / " + callback.ExtendedResult);
			bool transient = callback.Result == EResult.TryAnotherCM || callback.Result == EResult.ServiceUnavailable || callback.Result == EResult.Busy || callback.Result == EResult.Timeout || callback.Result == EResult.Fail;
			if (transient && logOnAttempts < 6 && TryReadLogin(out _, out _))
			{
				logOnAttempts++;
				Message = Texts.Say("这台 Steam 服务器没接受，换一台再试……", "That Steam server did not take it, trying another...");
				MarkCurrentServerBad();
				ClearBestCm();
				logOnElsewhere = true;
				client.Disconnect();
				return;
			}
			refusal = "Steam did not take the remembered sign-in (" + callback.Result + ")";
			if (!wanted)
			{
				logOnAttempts = 0;
				Account = "";
				State = SessionState.SignedOut;
				return;
			}
			DeleteLogin();
			Account = "";
			State = SessionState.SignedOut;
			Message = Texts.Say("Steam 没有接受登录（" + callback.Result + "），请重新登录。", "Steam did not accept the sign-in (" + callback.Result + "); please sign in again.");
			StartQr();
		}

		/// <summary>The server of this connection goes to the back of the list (SteamKit2 keeps the marking to itself).</summary>
		private static void MarkCurrentServerBad()
		{
			try
			{
				var endPoint = client?.CurrentEndPoint;
				if (endPoint != null)
				{
					var (h, p) = ExtractHostPort(endPoint);
					if (!string.IsNullOrEmpty(h)) lock (badCmEndpoints) { badCmEndpoints.Add(h + ":" + p); }
					var mark = typeof(SteamKit2.Discovery.SmartCMServerList).GetMethod("TryMark", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic);
					if (mark != null)
					{
						mark.Invoke(client.Servers, new object[] { endPoint, ProtocolTypes.WebSocket | ProtocolTypes.Tcp, SteamKit2.Discovery.ServerQuality.Bad });
						Log("server " + endPoint + " marked bad");
					}
				}
			}
			catch (Exception e)
			{
				Log("could not mark the server: " + e.Message);
			}
		}

		private static void OnLoggedOff(SteamUser.LoggedOffCallback callback)
		{
			Log("signed off by Steam: " + callback.Result);
			refusal = "signed off by Steam (" + callback.Result + ")";
			State = SessionState.SignedOut;
			Message = Texts.Say("Steam 让这次登录下线了（" + callback.Result + "）。", "Steam signed this session off (" + callback.Result + ").");
		}

		private static void LogOn(string account, string token)
		{
			Account = account;
			State = SessionState.LoggingOn;
			user.LogOn(new SteamUser.LogOnDetails
			{
				Username = account,
				AccessToken = token,
				ShouldRememberPassword = true,
				LoginID = machine.LoginId,
				ClientOSType = OsType,
			});
		}

		// ---- signing in ----

		private static AuthSessionDetails Details(string account = null, string password = null, bool preferCode = false)
		{
			return new AuthSessionDetails
			{
				Username = account,
				Password = password,
				IsPersistentSession = true,
				DeviceFriendlyName = "RimWorld (Android)",
				ClientOSType = OsType,
				// A QR code is approved by scanning it; Steam Guard only takes part in a password sign-in.
				Authenticator = account != null ? new Guard(preferCode) : null,
			};
		}

		private static void CancelAuth()
		{
			authCancel?.Cancel();
			authCancel = null;
			codeSource?.TrySetCanceled();
			codeSource = null;
		}

		/// <summary>A QR code for the Steam app to approve; it renews itself until it is used.</summary>
		private static void StartQr()
		{
			long mySeq = Interlocked.Increment(ref authOpSeq);
			passwordAuthActive = false;
			CancelAuth();
			if (!connected)
			{
				return;
			}
			var cancel = authCancel = new CancellationTokenSource();
			Task.Run(async () =>
			{
				try
				{
					Log("asking for a QR code");
					Task<QrAuthSession> qrTask = client.Authentication.BeginAuthSessionViaQRAsync(Details());
					Task done = await Task.WhenAny(qrTask, Task.Delay(15000, cancel.Token));
					if (done != qrTask)
					{
						try { cancel.Cancel(); } catch (Exception) { }
						if (Interlocked.Read(ref authOpSeq) != mySeq) return;
						Log("QR code request timed out (15s)");
						QrUrl = "";
						if (State == SessionState.SignedOut)
						{
							Message = Texts.Say("获取登录二维码超时（15 秒无响应），可直接使用下方账密登录或点击「换节点重连」。", "QR code timed out (15s); use password login or switch node.");
						}
						return;
					}
					QrAuthSession session = await qrTask;
					if (cancel.IsCancellationRequested || Interlocked.Read(ref authOpSeq) != mySeq) return;
					QrUrl = session.ChallengeURL;
					Log("QR code ready");
					session.ChallengeURLChanged = () => QrUrl = session.ChallengeURL;
					AuthPollResult result = await session.PollingWaitForResultAsync(cancel.Token);
					Signed(result);
				}
				catch (Exception e) when (cancel.IsCancellationRequested || e is OperationCanceledException || Interlocked.Read(ref authOpSeq) != mySeq)
				{
				}
				catch (Exception e)
				{
					Log("QR sign-in failed: " + e.Message);
					QrUrl = "";
					if (State == SessionState.SignedOut && Interlocked.Read(ref authOpSeq) == mySeq)
					{
						Message = Texts.Say("二维码登录出错：", "The QR sign-in failed: ") + e.Message;
					}
				}
			});
		}

		/// <summary>The account name and password, typed by the player: used for this sign-in only.</summary>
		public static void SignInWithPassword(string account, string password, bool preferCode = false)
		{
			string acc = (account ?? "").Trim();
			long mySeq = Interlocked.Increment(ref authOpSeq);
			CancelAuth();
			pendingAuthAccount = acc;
			pendingAuthPassword = password;
			passwordAuthActive = true;
			QrUrl = "";
			Account = acc;
			State = SessionState.Authenticating;
			Message = "";
			ConnectPhase = (connected && client != null) ? "正在向 Steam 验证账号密码…" : "正在连接 Steam 节点以验证账号…";
			Task.Run(async () =>
			{
				CancellationTokenSource cancel = null;
				try
				{
					if (!connected || client == null)
					{
						wanted = true;
						Connect();
						var waited = Stopwatch.StartNew();
						while ((!connected || client == null) && waited.ElapsedMilliseconds < 12000 && wanted && Interlocked.Read(ref authOpSeq) == mySeq)
						{
							await Task.Delay(150);
						}
					}
					if (Interlocked.Read(ref authOpSeq) != mySeq || !wanted)
					{
						return;
					}
					if (!connected || client == null)
					{
						ClearPendingAuth();
						State = SessionState.SignedOut;
						ConnectPhase = "";
						Message = Texts.Say("尚未连上 Steam 节点，请先点击「换节点重连」或配置代理后再试。", "Not connected to Steam yet; switch node or check proxy.");
						return;
					}

					cancel = authCancel = new CancellationTokenSource();
					if (Interlocked.Read(ref authOpSeq) != mySeq)
					{
						return;
					}
					ConnectPhase = "正在向 Steam 验证账号密码…";
					Task<CredentialsAuthSession> beginTask = client.Authentication.BeginAuthSessionViaCredentialsAsync(Details(acc, password, preferCode));
					Task completed = await Task.WhenAny(beginTask, Task.Delay(15000, cancel.Token));
					if (completed != beginTask)
					{
						try { cancel.Cancel(); } catch (Exception) { }
						if (Interlocked.Read(ref authOpSeq) != mySeq) return;
						Log("password sign-in BeginAuthSession timed out (15s)");
						ClearPendingAuth();
						passwordAuthActive = false;
						MarkCurrentServerBad();
						ClearBestCm();
						State = SessionState.SignedOut;
						ConnectPhase = "";
						Message = Texts.Say("验证请求超时（15 秒无响应），已标记当前异常节点，请点击「换节点重连」后重试。", "Sign-in request timed out (15s); marked node bad. Please switch node and retry.");
						StartQr();
						return;
					}
					CredentialsAuthSession session = await beginTask;
					AuthPollResult result = await session.PollingWaitForResultAsync(cancel.Token);
					ClearPendingAuth();
					Signed(result);
				}
				catch (Exception e) when ((cancel != null && cancel.IsCancellationRequested) || e is OperationCanceledException || Interlocked.Read(ref authOpSeq) != mySeq)
				{
				}
				catch (Exception e)
				{
					Log("password sign-in failed: " + e.Message);
					if (Interlocked.Read(ref authOpSeq) != mySeq) return;
					ClearPendingAuth();
					passwordAuthActive = false;
					State = SessionState.SignedOut;
					ConnectPhase = "";
					if (e is AuthenticationException auth)
					{
						if (auth.Result == EResult.InvalidPassword)
							Message = Texts.Say("账号或密码不对。", "Wrong account name or password.");
						else if (auth.Result == EResult.RateLimitExceeded || auth.Result == EResult.AccountLoginDeniedThrottle)
							Message = Texts.Say("登录尝试过于频繁，请稍等几分钟后再试。", "Too many sign-in attempts; please try again in a few minutes.");
						else if (auth.Result == EResult.TwoFactorCodeMismatch)
							Message = Texts.Say("5 位 Steam 令牌验证码不正确，请确认未过期后重试。", "The 5-digit Steam Guard code was incorrect; check and retry.");
						else if (auth.Result == EResult.Expired)
							Message = Texts.Say("登录验证已超时失效，请重新登录。", "The authentication session expired; please sign in again.");
						else
							Message = Texts.Say("登录出错：", "Signing in failed: ") + e.Message;
					}
					else
					{
						Message = Texts.Say("登录出错：", "Signing in failed: ") + e.Message;
					}
					StartQr();
				}
				finally
				{
					if (Interlocked.Read(ref authOpSeq) == mySeq)
					{
						passwordAuthActive = false;
					}
				}
			});
		}

		/// <summary>Switch an active push confirmation flow to offline 5-digit TOTP DeviceCode mode.</summary>
		public static void SwitchApprovalToCode()
		{
			string acc = pendingAuthAccount;
			string pwd = pendingAuthPassword;
			if (!string.IsNullOrEmpty(acc) && !string.IsNullOrEmpty(pwd))
			{
				Log("switching WaitingApproval -> DeviceCode mode");
				SignInWithPassword(acc, pwd, preferCode: true);
				return;
			}
			Interlocked.Increment(ref authOpSeq);
			passwordAuthActive = false;
			ClearPendingAuth();
			State = SessionState.SignedOut;
			ConnectPhase = "";
			Message = Texts.Say("请重新输入账号密码，并保持「5 位动态码」模式登录。", "Please sign in with password using 5-digit code mode.");
			StartQr();
		}

		/// <summary>The code Steam Guard asked for.</summary>
		public static void SubmitCode(string code)
		{
			State = SessionState.Authenticating;
			ConnectPhase = "正在校验 Steam 令牌验证码…";
			codeSource?.TrySetResult(code.Trim());
		}

		/// <summary>Back to the QR code and the password form (a sign-in under way is given up).</summary>
		public static void Restart()
		{
			Interlocked.Increment(ref authOpSeq);
			passwordAuthActive = false;
			ClearPendingAuth();
			State = SessionState.SignedOut;
			ConnectPhase = "";
			Message = "";
			StartQr();
		}

		private static void Signed(AuthPollResult result)
		{
			ClearPendingAuth();
			passwordAuthActive = false;
			WriteLogin(result.AccountName, result.RefreshToken);
			LogOn(result.AccountName, result.RefreshToken);
		}

		public static void SignOut()
		{
			Interlocked.Increment(ref authOpSeq);
			passwordAuthActive = false;
			ClearPendingAuth();
			DeleteLogin();
			Account = "";
			if (connected)
			{
				user.LogOff();
			}
			depotKey = null;
			State = SessionState.SignedOut;
			ConnectPhase = "";
			Message = "";
			if (connected)
			{
				StartQr();
			}
		}

		/// <summary>Steam Guard, through the window.</summary>
		private sealed class Guard : IAuthenticator
		{
			private readonly bool preferCode;

			public Guard(bool preferCode = false)
			{
				this.preferCode = preferCode;
			}

			public Task<string> GetDeviceCodeAsync(bool previousCodeWasIncorrect)
			{
				return Ask(previousCodeWasIncorrect ? Texts.Say("验证码不对，请再输入一次 Steam 手机令牌里的验证码：", "The code was wrong; enter the code from the Steam Mobile Authenticator again:") : Texts.Say("输入 Steam 手机令牌（Steam App 里）的验证码：", "Enter the code from the Steam Mobile Authenticator (in the Steam app):"));
			}

			public Task<string> GetEmailCodeAsync(string email, bool previousCodeWasIncorrect)
			{
				return Ask((previousCodeWasIncorrect ? Texts.Say("验证码不对。", "The code was wrong. ") : "") + Texts.Say("输入 Steam 发到 " + email + " 的验证码：", "Enter the code Steam sent to " + email + ":"));
			}

			public Task<bool> AcceptDeviceConfirmationAsync()
			{
				if (preferCode)
				{
					Log("preferCode=true: skipping device push confirmation, requesting 5-digit DeviceCode");
					return Task.FromResult(false);
				}
				State = SessionState.WaitingApproval;
				ConnectPhase = "等待手机 Steam App 批准登录…";
				return Task.FromResult(true);
			}

			private static Task<string> Ask(string prompt)
			{
				var source = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
				codeSource = source;
				CodePrompt = prompt;
				ConnectPhase = "等待输入 Steam 令牌验证码…";
				State = SessionState.NeedCode;
				return source.Task;
			}
		}

		private static bool TryReadLogin(out string account, out string token)
		{
			account = token = null;
			try
			{
				if (!File.Exists(LoginFile))
				{
					return false;
				}
				string[] lines = File.ReadAllLines(LoginFile);
				if (lines.Length < 2 || lines[0].Length == 0 || lines[1].Length == 0)
				{
					return false;
				}
				account = lines[0];
				token = lines[1];
				return true;
			}
			catch (Exception e)
			{
				Log("the remembered sign-in could not be read: " + e.Message);
				return false;
			}
		}

		private static void WriteLogin(string account, string token)
		{
			try
			{
				File.WriteAllLines(LoginFile, new[] { account, token });
			}
			catch (Exception e)
			{
				Log("the sign-in could not be remembered: " + e.Message);
			}
		}

		private static void DeleteLogin()
		{
			try
			{
				File.Delete(LoginFile);
			}
			catch (Exception)
			{
			}
		}

		// ---- the update check ----

		/// <summary>
		/// The update check's sign-in (Updates): connected if need be and signed in with the remembered token, without a
		/// word on the screen. Null once signed in, else why not, for the log: no remembered sign-in, a token Steam does not
		/// take, no connection, or not signed in within the time given. EndCheck follows, whatever came of it.
		/// </summary>
		public static async Task<string> SignInForCheck(TimeSpan patience)
		{
			checking = true;
			refusal = null;
			Connect();
			var waited = System.Diagnostics.Stopwatch.StartNew();
			while (true)
			{
				SessionState state = State;
				if (state == SessionState.Online && connected)
				{
					return null;
				}
				if (state == SessionState.SignedOut || state == SessionState.Off)
				{
					return refusal ?? (state == SessionState.Off ? "no connection to Steam" : "no remembered sign-in");
				}
				if (waited.Elapsed > patience)
				{
					return "not signed in after " + (int)patience.TotalSeconds + " s";
				}
				await Task.Delay(250);
			}
		}

		/// <summary>The update check is done with the connection: it goes, unless the window uses it.</summary>
		public static void EndCheck()
		{
			checking = false;
			if (!wanted && client != null && connected)
			{
				Disconnect();
			}
		}

		// ---- what the downloads need ----

		public static bool Online => State == SessionState.Online && connected;

		private static void RequireOnline()
		{
			if (!Online)
			{
				throw new InvalidOperationException(Texts.Say("没有登录 Steam。", "Not signed in to Steam."));
			}
		}

		/// <summary>The details of workshop items (with their required items or, for a collection, its items).</summary>
		public static Task<List<PublishedFileDetails>> Details(IReadOnlyList<ulong> ids)
		{
			return Details(ids, true);
		}

		/// <summary>
		/// What the update check compares (Updates): the items' versions, without their required items and with their
		/// descriptions cut short, so that a look at every installed mod costs little data.
		/// </summary>
		public static Task<List<PublishedFileDetails>> Versions(IReadOnlyList<ulong> ids)
		{
			return Details(ids, false);
		}

		private static async Task<List<PublishedFileDetails>> Details(IReadOnlyList<ulong> ids, bool full)
		{
			RequireOnline();
			var all = new List<PublishedFileDetails>();
			for (int at = 0; at < ids.Count; at += 50)
			{
				var request = new CPublishedFile_GetDetails_Request
				{
					includechildren = full,
					includetags = full,
					short_description = true,
					strip_description_bbcode = true,
					appid = App,
				};
				request.publishedfileids.AddRange(ids.Skip(at).Take(50));
				var response = await publishedFiles.GetDetails(request);
				if (response.Result != EResult.OK)
				{
					throw new Exception(Texts.Say("读取 mod 信息失败：", "Reading the items failed: ") + response.Result);
				}
				all.AddRange(response.Body.publishedfiledetails);
			}
			return all;
		}

#if HEADLESS_WORKSHOP
		internal static ulong OnlineUser => Online ? client?.SteamID?.ConvertToUInt64() ?? 0 : 0;

		internal static async Task<CPublishedFile_QueryFiles_Response> Browse(string query, uint sort,
			uint days, uint page, string[] tags)
		{
			RequireOnline();
			var request = new CPublishedFile_QueryFiles_Request
			{
				appid = App, query_type = sort, page = page, numperpage = 30,
				search_text = query, days = days, language = 6, match_all_tags = true,
				return_tags = true, return_children = true, return_short_description = true,
				strip_description_bbcode = true,
			};
			request.requiredtags.AddRange(tags);
			var response = await publishedFiles.QueryFiles(request);
			if (response.Result != EResult.OK) throw new Exception("工坊查询失败 " + response.Result);
			return response.Body;
		}

		internal static async Task<PublishedFileDetails> FullDetails(ulong id)
		{
			RequireOnline();
			var request = new CPublishedFile_GetDetails_Request
			{
				appid = App, includechildren = true, includetags = true,
				short_description = false, strip_description_bbcode = true, language = 6,
			};
			request.publishedfileids.Add(id);
			var response = await publishedFiles.GetDetails(request);
			if (response.Result != EResult.OK) throw new Exception("无法获取详情 " + response.Result);
			return response.Body.publishedfiledetails.FirstOrDefault();
		}
#endif

		/// <summary>The account's subscriptions for RimWorld.</summary>
		public static async Task<List<PublishedFileDetails>> Subscriptions()
		{
			RequireOnline();
			var all = new List<PublishedFileDetails>();
			for (uint page = 1; page <= 50; page++)
			{
				var request = new CPublishedFile_GetUserFiles_Request
				{
					steamid = client.SteamID.ConvertToUInt64(),
					appid = App,
					type = "mysubscriptions",
					page = page,
					numperpage = 100,
					return_children = true,
					return_tags = true,
					return_short_description = true,
					strip_description_bbcode = true,
				};
				var response = await publishedFiles.GetUserFiles(request);
				if (response.Result != EResult.OK)
				{
					throw new Exception(Texts.Say("读取订阅失败：", "Reading the subscriptions failed: ") + response.Result);
				}
				List<PublishedFileDetails> got = response.Body.publishedfiledetails;
				Log("subscriptions page " + page + ": " + got.Count + " of " + response.Body.total);
				all.AddRange(got);
				if (got.Count < 100 || all.Count >= response.Body.total)
				{
					break;
				}
			}
			return all;
		}

		public static async Task<byte[]> DepotKey()
		{
			RequireOnline();
			if (depotKey == null)
			{
				SteamApps.DepotKeyCallback key = await apps.GetDepotDecryptionKey(App, App);
				if (key.Result != EResult.OK)
				{
					throw new Exception(Texts.Say("这个账号没有下载 RimWorld 内容的权限（" + key.Result + "）。", "This account may not download RimWorld's content (" + key.Result + ")."));
				}
				depotKey = key.DepotKey;
			}
			return depotKey;
		}

		/// <summary>Steam's content servers ordered by measured latency + load.</summary>
		public static async Task<List<Server>> Servers()
		{
			RequireOnline();
			lock (serversLock)
			{
				if (servers != null && servers.Count > 0) return servers.ToList();
			}
			uint effectiveCell = PreferredCellId > 0 ? PreferredCellId : cellId;
			IReadOnlyCollection<Server> found;
			try
			{
				found = await content.GetServersForSteamPipe(effectiveCell);
			}
			catch (Exception e)
			{
				Log("content servers through the connection failed (" + e.Message + "), asking the web API");
				found = await ContentServerDirectoryService.LoadAsync(client.Configuration, effectiveCell, CancellationToken.None);
			}
			List<Server> usable = found
				.Where(s => (s.Type == "SteamCache" || s.Type == "CDN")
					&& (s.AllowedAppIds == null || s.AllowedAppIds.Length == 0 || s.AllowedAppIds.Contains(App)))
				.OrderBy(s => s.Type == "SteamCache" ? 0 : 1)
				.ThenBy(s => s.WeightedLoad)
				.ToList();
			if (usable.Count == 0) usable = found.ToList();

			// Probe top 10 mirrors in parallel (~1.8s max) when direct so highest-speed CDN mirror goes first
			if (string.IsNullOrEmpty(ActiveProxyUrl) && usable.Count > 1
				&& !"off".Equals(NetMode, StringComparison.OrdinalIgnoreCase))
			{
				try
				{
					var top = usable.Take(10).ToList();
					var rest = usable.Skip(10).ToList();
					var probed = await Task.WhenAll(top.Select(async s =>
					{
						int port = s.Port > 0 ? s.Port : (s.Protocol == Server.ConnectionProtocol.HTTP ? 80 : 443);
						int ms = await ProbeTcpRttAsync(s.Host, port, 1800).ConfigureAwait(false);
						return (s, ms);
					})).ConfigureAwait(false);
					usable = probed
						.OrderBy(x => x.ms == int.MaxValue ? 1 : 0)
						.ThenBy(x => x.ms)
						.ThenBy(x => x.s.WeightedLoad)
						.Select(x => x.s)
						.Concat(rest)
						.ToList();
				}
				catch (Exception) { }
			}

			lock (serversLock)
			{
				servers = usable;
				return servers.ToList();
			}
		}

		public static void MarkCdnServerSlow(Server slow)
		{
			if (slow == null) return;
			lock (serversLock)
			{
				if (servers == null || servers.Count <= 1) return;
				int idx = servers.FindIndex(s => string.Equals(s.Host, slow.Host, StringComparison.OrdinalIgnoreCase));
				if (idx >= 0 && idx < servers.Count - 1)
				{
					var copy = servers.ToList();
					Server moved = copy[idx];
					copy.RemoveAt(idx);
					copy.Add(moved);
					servers = copy;
					Log("demoted slow CDN mirror: " + slow.Host);
				}
			}
		}

		private static readonly Dictionary<string, (string token, DateTime until)> cdnTokens = new Dictionary<string, (string, DateTime)>();

		/// <summary>
		/// The token a content server of one of Steam's partners wants with every request (the servers in China are all
		/// partners'; without it they answer 403). Valve's own servers want none. Kept per host until it expires.
		/// </summary>
		public static async Task<string> CdnToken(Server server)
		{
			if (server.Type != "CDN" || string.IsNullOrEmpty(server.Host))
			{
				return null;
			}
			lock (cdnTokens)
			{
				if (cdnTokens.TryGetValue(server.Host, out var known) && known.until > DateTime.UtcNow.AddMinutes(2))
				{
					return known.token;
				}
			}
			RequireOnline();
			SteamContent.CDNAuthToken answer = await content.GetCDNAuthToken(App, App, server.Host);
			if (answer.Result != EResult.OK)
			{
				Log("no token for " + server.Host + ": " + answer.Result);
				return null;
			}
			lock (cdnTokens)
			{
				cdnTokens[server.Host] = (answer.Token, answer.Expiration);
			}
			return answer.Token;
		}

		public static Task<ulong> RequestCode(ulong manifest)
		{
			RequireOnline();
			return content.GetManifestRequestCode(App, App, manifest, "public");
		}

		public static Client Cdn => cdn;
	}
}
