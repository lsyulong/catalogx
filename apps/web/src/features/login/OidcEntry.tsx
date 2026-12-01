import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Divider } from 'antd';
import { Icon } from '../../components/Icon';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
export function OidcEntry() {
  const auth = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const started = useRef(false);
  const [error, setError] = useState('');
  const config = useQuery({
    queryKey: ['oidc-configuration'],
    queryFn: ({ signal }) =>
      api<components['schemas']['OidcConfiguration']>('/auth/oidc/config', { signal }),
    retry: false,
  });
  useEffect(() => {
    if (params.get('sso') !== 'complete' || started.current) return;
    started.current = true;
    void auth
      .completeSso()
      .then(() => navigate('/', { replace: true }))
      .catch((failure) =>
        setError(failure instanceof Error ? failure.message : '企业登录未完成，请重新发起登录'),
      );
  }, [params, auth, navigate]);
  return (
    <>
      {(error || params.get('sso') === 'failed') && (
        <Alert
          type="error"
          showIcon
          title={error || '企业身份验证未完成，请重新发起登录。'}
          style={{ marginBottom: 16 }}
        />
      )}
      {config.data?.enabled && (
        <>
          <Divider plain>企业身份</Divider>
          <Button
            icon={<Icon name="audit" size={17} />}
            block
            size="large"
            style={{ marginBottom: 16 }}
            loading={params.get('sso') === 'complete' && !error}
            onClick={() => window.location.assign('/api/v1/auth/oidc/start')}
          >
            {config.data.label}
          </Button>
        </>
      )}
    </>
  );
}
